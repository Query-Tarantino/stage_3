package org.ulpgc.tarantino.desktop;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Process scaling on one computer, with fresh volumes for each configuration. */
public final class LocalComparison {
    private final Path bundle;
    private final Path root;
    private final String commit;
    private final List<String> compose = List.of("docker","compose","-f","docker-compose.dev.yml");
    private final Map<String,String> env = new HashMap<>();

    LocalComparison(Path bundle,Path root,String project) throws IOException {
        this.bundle=bundle;
        this.root=root;
        commit=Files.readString(bundle.resolve("image-tag.txt")).strip();
        if (!commit.matches("[0-9a-f]{40}")) throw new IOException("Invalid package source commit");
        env.put("COMPOSE_PROJECT_NAME",project);
        env.put("COMPOSE_FILE","docker-compose.dev.yml");
        env.put("TARANTINO_CANDIDATES","mirror");
        env.put("TARANTINO_WARMUP_SECONDS","10");
        env.put("TARANTINO_MEASUREMENT_SECONDS","30");
    }

    public static void main(String[] args) throws Exception {
        if (args.length!=3) throw new IllegalArgumentException("Expected bundle directory, profile and group ID");
        var group=UUID.fromString(args[2]);
        Path work=Path.of(args[1]).resolve("campaigns").resolve(group.toString());
        new LocalComparison(Path.of(args[0]),work,"tarantino-local-"+group.toString().substring(0,8)).run();
    }

    private void run() throws Exception {
        Files.createDirectories(root.resolve("benchmarks/runs"));
        String running=command(List.of("docker","ps","--format","{{.Names}}"),null);
        for (String name : running.lines().toList()) if (!name.isBlank() && !name.startsWith(env.get("COMPOSE_PROJECT_NAME")+"-"))
            throw new IllegalStateException("Local comparison needs an idle Docker engine. Running: "+name);
        for (String file : List.of("workload","api","checks/expected.json","cluster/gateway","docker-compose.dev.yml",
                ".dockerignore","Dockerfile","bench/Dockerfile","worker/target/worker-1.0-SNAPSHOT.jar",
                "services/control/target/control-1.0-SNAPSHOT.jar","bench/target/bench-1.0-SNAPSHOT.jar","checks/target/checks-1.0-SNAPSHOT.jar")) {
            try (var files=Files.walk(bundle.resolve(file))) {
                for (Path from : files.toList()) {
                    Path dest=root.resolve(bundle.relativize(from));
                    if (Files.isDirectory(from)) Files.createDirectories(dest);
                    else { Files.createDirectories(dest.getParent()); Files.copy(from,dest,StandardCopyOption.REPLACE_EXISTING); }
                }
            }
        }
        Path manifest=root.resolve("workload/corpus.sha256");
        Path mirror=root.resolve("benchmarks/mirror");
        NodeDeployment.prepareMirror(root,root.resolve("benchmarks"),mirror);
        int books=Mirror.verify(mirror,manifest);
        System.out.println("Verified "+books+" books; building the local stack");
        compose("--profile","tools","build");
        for (int rep=1;rep<=3;rep++) repetition(rep,books);
    }

    private void repetition(int rep,int books) throws Exception {
        String id=host("manifest","start","benchmarks/runs","local-comparison","0","--","desktop","local-comparison","--repetition",String.valueOf(rep)).lines().reduce((a,b)->b).orElseThrow().strip();
        if (!id.matches("[0-9]{8}-[0-9]{6}-local-comparison-[0-9a-f]+")) throw new IOException("Invalid run ID: "+id);
        String run="benchmarks/runs/"+id;
        System.out.println("Opened run "+id);
        Path dir=root.resolve(run);
        Path stats=dir.resolve("nodes/local");
        Files.createDirectories(stats);
        var stat=process(hostArgs("stats",stats.toString())).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        stat.getOutputStream().close();
        try (var output=Files.newBufferedWriter(dir.resolve("log.txt"))) {
            int failures=0;
            for (int n=1;n<=4;n++) for (String design:List.of("local","grid")) {
                String trial="design-"+design+"-config-P"+n+"-rep-"+rep;
                env.put("TARANTINO_INDEX_DESIGN",design);
                report(output,"Starting "+trial);
                try {
                    compose("--profile","tools","down","-v");
                    compose("up","-d","--no-build","--wait","--wait-timeout","300","--scale","worker="+n);
                    bench("wait","PUBLISHED",String.valueOf(books),"1800");
                    bench("ready","http://gateway:8081","1800");
                    Files.createDirectories(dir.resolve("equivalence"));
                    tool("checks","equivalence","workload/expected/corpus-queries.json","--output",run+"/equivalence/"+trial+".json");
                    for (String clients:List.of("8","32")) {
                        report(output,trial+" · "+clients+" clients");
                        bench("load","http://gateway",run,clients,trial+"-clients-"+clients);
                    }
                    bench("search-latency",run,trial);
                } catch (IOException e) { failures++; report(output,"Failed "+trial+": "+e.getMessage()); }
                Path logs=dir.resolve("logs").resolve(trial).resolve("local");
                Files.createDirectories(logs);
                for (String service : List.of("worker","control","gateway"))
                    command(join(compose,"logs","--no-color","--timestamps",service),logs.resolve(service+".log"));
                try { bench("indexing",run,trial); host("manifest","trial",run,trial); }
                catch (IOException e) { failures++; report(output,e.getMessage()); }
            }
            stop(stat);
            if (Files.isRegularFile(stats.resolve("host.csv"))) Files.move(stats.resolve("host.csv"),dir.resolve("host.csv"),StandardCopyOption.REPLACE_EXISTING);
            for (int n=1;n<=4;n++) for (String design:List.of("local","grid"))
                bench("usage",run,"design-"+design+"-config-P"+n+"-rep-"+rep);
            Files.writeString(dir.resolve("measurement-sources.txt"),"host.csv: operator host JVM\nnodes/local/stats.csv: Docker engine containers\n");
            if (failures>0) throw new IOException(failures+" trial operations failed");
        } finally {
            stop(stat);
            try { host("manifest","finish",run); } finally { compose("--profile","tools","down","-v"); }
        }
    }

    private static void report(Writer file,String line) throws IOException {
        System.out.println(line);
        file.write(java.time.Instant.now()+" "+line+"\n"); file.flush();
    }
    private static void stop(Process p) throws InterruptedException {
        if (p.isAlive()) { p.destroy(); if (!p.waitFor(5,TimeUnit.SECONDS)) { p.destroyForcibly(); p.waitFor(); } }
    }
    private List<String> hostArgs(String... args) {
        return join(List.of(Commands.javaExecutable(),"-Dtarantino.packaged.commit="+commit,"-jar","bench/target/bench-1.0-SNAPSHOT.jar"),args);
    }
    private String host(String... args) throws Exception { return command(hostArgs(args),null); }
    private void compose(String... args) throws Exception { command(join(compose,args),null); }
    private void bench(String... args) throws Exception { tool("bench",args); }
    private void tool(String service,String... args) throws Exception {
        command(join(join(compose,"run","--rm","-T","--no-deps","-e","TARANTINO_PUBLIC_URL=http://gateway",
            "-e","TARANTINO_OPERATIONAL_URL=http://gateway:8081","-e","TARANTINO_WARMUP_SECONDS=10","-e","TARANTINO_MEASUREMENT_SECONDS=30",service),args),null);
    }
    private static List<String> join(List<String> first,String... rest) {
        var result=new ArrayList<>(first); result.addAll(List.of(rest)); return result;
    }
    private ProcessBuilder process(List<String> args) {
        var builder=Commands.builder(root,args).redirectErrorStream(true);
        builder.environment().putAll(env);
        return builder;
    }
    private String command(List<String> args,Path output) throws IOException,InterruptedException {
        var builder=process(args);
        if (output!=null) builder.redirectOutput(output.toFile());
        Process p=builder.start(); p.getOutputStream().close();
        String last="";
        try (var reader=p.inputReader(StandardCharsets.UTF_8)) {
            var tail=new ArrayDeque<String>();
            String line;
            while ((line=reader.readLine())!=null) {
                if (tail.size()==25) tail.removeFirst(); tail.add(line);
                if (args.contains("manifest")) System.out.println(line);
            }
            last=String.join("\n",tail);
            if (p.waitFor()!=0) throw new IOException(args+" failed: "+last);
            return last;
        } finally { if (p.isAlive()) p.destroyForcibly(); }
    }
}
