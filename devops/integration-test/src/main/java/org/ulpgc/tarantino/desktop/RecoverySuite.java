package org.ulpgc.tarantino.desktop;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/** Runs one of the thirteen recovery scenarios against an isolated development Compose stack. */
public final class RecoverySuite {
    private static final List<String> POINTS=List.of("crawler:after-claim","crawler:after-datalake-write","crawler:after-replication",
        "crawler:after-downloaded","crawler:after-dequeue","indexer:after-dequeue","indexer:during-batch-write",
        "indexer:after-publish","indexer:after-mark");
    private final Path root=Path.of("").toAbsolutePath();
    private final Map<String,String> env=new HashMap<>();
    private final List<String> compose=List.of("docker","compose","-f","docker-compose.dev.yml","--env-file","scripts/recovery/recovery.env");
    private final String row;
    private final String design;
    private final String take;
    private final Path journal;
    private String run;
    private Instant failedAt;

    public static void main(String[] args) throws Exception {
        if (args.length!=1 || !args[0].matches("(0[1-9]|1[0-3])(-[a-z-]+)?"))
            throw new IllegalArgumentException("Expected recovery row 01 through 13");
        new RecoverySuite(args[0].substring(0,2)).execute();
    }

    private RecoverySuite(String row) throws IOException {
        this.row=row;
        design=System.getenv().getOrDefault("TARANTINO_INDEX_DESIGN","local");
        take=System.getenv().getOrDefault("TARANTINO_QUEUE_TAKE","transactional");
        if (!Set.of("local","grid").contains(design) || !Set.of("transactional","plain").contains(take))
            throw new IllegalArgumentException("Invalid design or queue take");
        env.put("COMPOSE_PROJECT_NAME","tarantino-recovery-"+UUID.randomUUID().toString().substring(0,8));
        env.put("COMPOSE_FILE","docker-compose.dev.yml");
        env.put("TARANTINO_INDEX_DESIGN",design);
        env.put("TARANTINO_QUEUE_TAKE",take);
        Path output=root.resolve("benchmarks/tmp.noindex");
        Files.createDirectories(output);
        journal=Files.createTempFile(output,"recovery-"+row+"-",".log");
    }

    private void execute() throws Exception {
        try {
            call(compose,"build","bench");
            int number=Integer.parseInt(row);
            if (number<=9) crash(POINTS.get(number-1));
            else {
                if (number<13) env.put("TARANTINO_CANDIDATES","mirror");
                up(3,"--build");
                switch(number) {
                    case 10 -> {
                        bench("wait","INDEXING");
                        String worker=first("worker");
                        failedAt=Instant.now(); call(List.of("docker"),"pause",worker);
                        try { Thread.sleep(Duration.ofSeconds(10)); } finally { call(List.of("docker"),"unpause",worker); }
                    }
                    case 11 -> {
                        bench("wait","QUEUED");
                        String old=leader();
                        String container=containerForLeader(old);
                        failedAt=Instant.now(); call(List.of("docker"),"kill",container);
                        try { await(60,()->leader(),s->!s.isBlank() && !s.equals(old)); } finally { call(List.of("docker"),"start",container); }
                    }
                    case 12 -> {
                        bench("wait","QUEUED"); failedAt=Instant.now(); call(compose,"stop","mongo");
                        try { Thread.sleep(Duration.ofSeconds(10)); } finally { call(compose,"start","mongo"); }
                    }
                    case 13 -> { failedAt=Instant.now().plusSeconds(20); open(); queryDuringFailure(); return; }
                    default -> throw new IllegalArgumentException(row);
                }
            }
            if (run==null) open();
            recover();
        } finally {
            try {
                if (run!=null) {
                    Path folder=root.resolve("benchmarks/runs").resolve(run);
                    try {
                        for (String service : call(compose,"config","--services").lines().toList())
                            if (service.matches("[a-z][a-z0-9-]*")) logs(folder.resolve("logs/"+service+".log"),compose,"logs","--no-color","--timestamps",service);
                        host("manifest","finish","benchmarks/runs/"+run);
                    } finally { Files.copy(journal,folder.resolve("log.txt"),StandardCopyOption.REPLACE_EXISTING); }
                }
            } finally { call(compose,"--profile","*","down","-v"); }
        }
    }

    private void crash(String point) throws Exception {
        env.put("TARANTINO_CRASH_AT",point);
        up(1,"--build");
        env.remove("TARANTINO_CRASH_AT");
        String worker=first("worker");
        await(120,()->inspect(worker,"{{.State.Health.Status}} {{.State.Status}}"),s->s.startsWith("healthy") || s.endsWith("exited"));
        up(3,"--no-recreate");
        String ended=await(120,()->inspect(worker,"{{.State.Status}} {{.State.ExitCode}} {{.State.FinishedAt}}"),s->s.startsWith("exited 1 "));
        failedAt=Instant.parse(ended.split(" ")[2]);
        open();
        logs(root.resolve("benchmarks/runs/"+run+"/logs/worker-crashed.log"),List.of("docker"),"logs","--timestamps",worker);
        // Keep the worker's hostname and its anonymous datalake volume while disarming it.
        String name=inspect(worker,"{{.Name}}").substring(1);
        String hostname=inspect(worker,"{{.Config.Hostname}}");
        String network=inspect(worker,"{{range $network, $_ := .NetworkSettings.Networks}}{{$network}}{{end}}");
        String image=inspect(worker,"{{.Config.Image}}");
        List<String> config=new ArrayList<>(List.of("docker","run","--detach","--name",name,"--hostname",hostname,"--network",network,
            "--network-alias","worker","--volumes-from",worker));
        for (String kv:inspect(worker,"{{range .Config.Env}}{{println .}}{{end}}").lines().toList()) {
            config.add("--env"); config.add(kv.startsWith("TARANTINO_CRASH_AT=")?"TARANTINO_CRASH_AT=":kv);
        }
        for (String kv:inspect(worker,"{{range $k,$v := .Config.Labels}}{{$k}}={{$v}}{{println}}{{end}}").lines().filter(s->s.startsWith("com.docker.compose.")).toList()) {
            config.add("--label");config.add(kv);
        }
        call(List.of("docker"),"rename",worker,name+"-crashed");
        call(config,image);
        call(List.of("docker"),"rm",worker);
        up(3,"--no-recreate");
    }

    private void queryDuringFailure() throws Exception {
        try(var executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var pending=executor.submit(()->{recover();return true;});
            Thread.sleep(Duration.ofSeconds(20));
            call(List.of("docker"),"kill",first("worker")); up(3,"--no-recreate");
            pending.get();
        }
    }
    private void up(int workers,String flag) throws Exception { call(compose,"up","-d",flag,"--scale","worker="+workers,"--scale","control=2"); }
    private String first(String service) throws Exception {
        return call(compose,"ps","--all","--quiet",service).lines().filter(s->s.matches("[0-9a-f]{12,64}")).findFirst().orElseThrow();
    }
    private String leader() throws Exception {
        return call(compose,"exec","-T","mongo","mongosh","--quiet","tarantino","--eval",
            "print((db.cluster_state.findOne({_id:'control-leader'})?.holder || '').replace(/^control-/,''))").strip();
    }
    private String containerForLeader(String host) throws Exception {
        for (String id:call(compose,"ps","--quiet","control").lines().toList())
            if (inspect(id,"{{.Config.Hostname}}").equals(host)) return id;
        throw new IOException("Elected leader is not a control container of this stack");
    }
    private String inspect(String id,String field) throws Exception { return call(List.of("docker"),"inspect","--format",field,id).strip(); }
    private interface Probe { String get() throws Exception; }
    private static String await(int seconds,Probe probe,Predicate<String> ready) throws Exception {
        Instant limit=Instant.now().plusSeconds(seconds);
        do { String value=probe.get(); if (ready.test(value)) return value; Thread.sleep(1000); } while(Instant.now().isBefore(limit));
        throw new IOException("Timed out waiting for recovery transition");
    }
    private void open() throws Exception {
        String experiment="recovery-"+row+"-"+design+"-"+take+"-r3";
        String output=host("manifest","start","benchmarks/runs",experiment,"0","--","desktop","recovery",row);
        run=output.lines().filter(line->line.matches("[0-9]{8}-[0-9]{6}-"+experiment+"-[0-9a-f]+")).findFirst().orElseThrow();
        Files.createDirectories(root.resolve("benchmarks/runs/"+run+"/logs"));
        System.out.println("Opened run "+run+"; failed_at "+failedAt);
    }
    private String host(String... args) throws Exception {
        return call(List.of(Commands.javaExecutable(),"-jar","bench/target/bench-1.0-SNAPSHOT.jar"),args);
    }
    private void recover() throws Exception { bench("recovery",row,run,failedAt.toString()); }
    private void bench(String... args) throws Exception {
        call(join(compose,"run","--rm","-T","-e","TARANTINO_PUBLIC_URL=http://gateway","-e","TARANTINO_OPERATIONAL_URL=http://control:7004",
            "-e","TARANTINO_WORKLOAD=workload","bench"),args);
    }
    private static List<String> join(List<String> first,String... rest) { var list=new ArrayList<>(first);list.addAll(List.of(rest));return list; }
    private ProcessBuilder builder(List<String> prefix,String... args) {
        var builder=Commands.builder(root,join(prefix,args)).redirectErrorStream(true);
        builder.environment().putAll(env);
        return builder;
    }
    private void logs(Path path,List<String> prefix,String... args) throws Exception {
        var process=builder(prefix,args).redirectOutput(path.toFile()).start();
        process.getOutputStream().close();
        if (process.waitFor()!=0) throw new IOException("Could not save "+path);
    }
    private String call(List<String> prefix,String... args) throws Exception {
        Process process=builder(prefix,args).start();
        process.getOutputStream().close();
        try(var reader=process.inputReader(StandardCharsets.UTF_8);var log=Files.newBufferedWriter(journal,StandardOpenOption.APPEND)) {
            var tail=new ArrayDeque<String>();String line;
            while((line=reader.readLine())!=null) { log.write(line);log.newLine();System.out.println(line);
                if (tail.size()==100) tail.removeFirst();tail.add(line); }
            if (process.waitFor()!=0) throw new IOException("Recovery operation failed: "+String.join("\n",tail));
            return String.join("\n",tail);
        } finally { if(process.isAlive()) process.destroyForcibly(); }
    }
}
