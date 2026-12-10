package org.ulpgc.tarantino.desktop;

import java.io.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;

public final class NodeDeployment {
    private final Path bundle;
    private final Path directory;
    private final GroupRegistry.Group group;
    private final GroupRegistry.Member member;
    private final String project;

    public NodeDeployment(Path bundle, Path home, GroupRegistry.Group group, GroupRegistry.Member member) {
        this.bundle = bundle.toAbsolutePath();
        this.directory = home.resolve("deployments").resolve(group.id().toString());
        this.group = group;
        this.member = member;
        this.project = "tarantino-" + group.id().toString().substring(0, 12);
    }

    public static String mongoUri(GroupRegistry.Group group) {
        return "mongodb://" + List.of("n1", "n2", "n3").stream()
            .map(seat -> group.seat(seat).orElseThrow(() -> new IllegalStateException("Waiting for " + seat)).host() + ":27017")
            .collect(Collectors.joining(",")) + "/tarantino?replicaSet=tarantino-rs&w=majority&serverSelectionTimeoutMS=4000";
    }

    public void prepare(Consumer<String> progress) throws Exception {
        if (member.seat() == null) throw new IllegalStateException("Choose a seat first");
        Files.createDirectories(directory);
        progress.accept("Comprobando Docker y Compose");
        docker("info", "--format", "{{.ServerVersion}}");
        docker("compose","version");
        if (member.seat().equals("operator")) return;
        String mongo = mongoUri(group);
        progress.accept("Verificando corpus");
        Path mirror = directory.resolve("mirror");
        prepareMirror(bundle,directory,mirror);
        String tag = Files.readString(bundle.resolve("image-tag.txt")).strip();
        if (!tag.matches("[0-9a-f]{40}")) throw new IOException("Invalid distribution commit");
        var services = new LinkedHashMap<String,Object>();
        var volumes = new LinkedHashMap<String,Object>();
        String seat = member.seat();
        boolean server = !seat.equals("n4");
        Map<String,String> env = new TreeMap<>();
        Properties settings = new Properties();
        try (Reader reader = Files.newBufferedReader(bundle.resolve("cluster/timing.env"))) { settings.load(reader); }
        for (String key : settings.stringPropertyNames()) env.put(key,settings.getProperty(key));
        env.put("TARANTINO_NODE",seat);
        env.put("TARANTINO_COMMIT",tag);
        env.put("TARANTINO_ADVERTISE_HOST",member.host());
        env.put("TARANTINO_MONGO_URI",mongo);
        env.put("TARANTINO_HAZELCAST_CLUSTER",project);
        env.put("TARANTINO_HAZELCAST", group.members().stream().filter(m -> m.seat()!=null && !m.seat().equals("operator"))
            .map(m -> m.host()+":5701").collect(Collectors.joining(",")));
        env.put("TARANTINO_CONSUL","http://consul:8500");
        env.put("TARANTINO_WORKLOAD","/app/workload");
        env.put("TARANTINO_MIRROR","/data/mirror");
        env.put("TARANTINO_INDEX_DESIGN","local");
        env.put("TARANTINO_ROLES",String.join(",",member.roles()));
        env.put("TARANTINO_PUBLIC_PORT","8080");

        List<String> consul = new ArrayList<>(List.of("agent","-node="+seat,"-bind=0.0.0.0","-client=0.0.0.0",
            "-advertise="+member.host(),"-datacenter="+project,"-data-dir=/consul/data"));
        if (server) consul.addAll(List.of("-server","-bootstrap-expect=3"));
        for (String node : List.of("n1","n2","n3")) consul.add("-retry-join="+group.seat(node).orElseThrow().host());
        services.put("consul",Map.of("image","hashicorp/consul:1.22.5","command",consul,"ports",List.of("8300:8300","8301:8301","8301:8301/udp","8302:8302","8302:8302/udp","8500:8500"),"volumes",List.of("consul-data:/consul/data")));
        volumes.put("consul-data",Map.of());
        if (server) {
            services.put("mongo",Map.of("image","mongo:7.0.48","command",List.of("--replSet","tarantino-rs","--bind_ip_all","--setParameter","disableSplitHorizonIPCheck=true"),
                "ports",List.of(member.host()+":27017:27017"),"environment",Map.of("TARANTINO_MONGO_URI",mongo,"TARANTINO_ACCEPT_ELECTED_PRIMARY","true"),
                "volumes",List.of("mongo-data:/data/db",bind(bundle.resolve("cluster/mongo"),"/init"))));
            volumes.put("mongo-data",Map.of());
        }
        List<Object> mounts = List.of(bind(bundle.resolve("workload"),"/app/workload"),bind(mirror,"/data/mirror"));
        List<Object> workerMounts = new ArrayList<>(mounts);
        workerMounts.add("datalake:/data/datalake");
        volumes.put("datalake",Map.of());
        var worker = new TreeMap<>(env);
        worker.put("TARANTINO_WORKER_ID",seat+"-w1");
        worker.put("TARANTINO_DATALAKE","/data/datalake");
        worker.put("JAVA_TOOL_OPTIONS","-Xmx3g -XX:+ExitOnOutOfMemoryError");
        services.put("worker",app("worker",worker,workerMounts,List.of("7000:7000","5701:5701"),tag));
        if (server) services.put("control",app("control",env,mounts,List.of("7004:7004"),tag));
        if (List.of("n1","n2").contains(seat)) services.put("gateway",app("gateway",env,List.of(),List.of("8080:8080","8081:8081"),tag));
        StateFiles.save(directory.resolve("compose.json"),Map.of("name",project,"services",services,"volumes",volumes));
        progress.accept("Iniciando servicios de infraestructura");
        if (server) compose("up","-d","mongo","consul"); else compose("up","-d","consul");
        if (seat.equals("n1")) {
            progress.accept("Esperando al quórum de MongoDB");
            compose("exec","-T","mongo","mongosh","--quiet","--file","/init/init-replica-set.js");
        }
        progress.accept("Iniciando servicios de " + seat);
        compose("up","-d");
    }

    private Map<String,Object> app(String service, Map<String,String> env,List<?> mounts,List<String> ports,String tag) {
        Map<String,Object> build = new LinkedHashMap<>();
        build.put("context",bundle.toString());
        if (service.equals("gateway")) build.put("dockerfile","cluster/gateway/Dockerfile");
        else build.put("args",Map.of("JAR",service.equals("worker")
            ? "worker/target/worker-1.0-SNAPSHOT.jar" : "services/control/target/control-1.0-SNAPSHOT.jar"));
        return Map.of("image","tarantino-desktop-"+service+":"+tag,"build",build,"pull_policy","build",
            "environment",env,"volumes",mounts,"ports",ports.stream().map(p -> member.host()+":"+p).toList(),"restart","on-failure:5");
    }

    private static Map<String,Object> bind(Path source,String target) {
        return Map.of("type","bind","source",source.toString(),"target",target,"read_only",true);
    }

    public static void prepareMirror(Path bundle, Path directory, Path mirror) throws Exception {
        Path manifest = bundle.resolve("workload/corpus.sha256");
        if (Files.exists(mirror)) {
            Mirror.verify(mirror,manifest);
            return;
        }
        String image = "querytarantino/tarantino-corpus:"+Mirror.digest(manifest).substring(0,12);
        Path temporary = Files.createTempDirectory(directory,"mirror-");
        String container = Commands.run(directory,Duration.ofMinutes(30),List.of("docker","create","--platform","linux/amd64",image,"true"))
            .lines().reduce((a,b)->b).orElseThrow();
        try {
            Commands.run(directory,Duration.ofMinutes(15),List.of("docker","cp",container+":/corpus/.",temporary.toString()));
            Mirror.verify(temporary,manifest);
            Files.move(temporary,mirror);
        } finally {
            Commands.run(directory,Duration.ofMinutes(1),List.of("docker","rm",container));
            if (Files.exists(temporary)) {
                try (var files = Files.walk(temporary)) {
                    for (Path path : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
                }
            }
        }
    }

    private String docker(String... args) throws Exception {
        var command = new ArrayList<>(List.of("docker"));
        command.addAll(List.of(args));
        return Commands.run(directory,Duration.ofMinutes(15),command);
    }

    private void compose(String... args) throws Exception {
        var command = new ArrayList<>(List.of("compose","-f",directory.resolve("compose.json").toString()));
        command.addAll(List.of(args));
        docker(command.toArray(String[]::new));
    }
}
