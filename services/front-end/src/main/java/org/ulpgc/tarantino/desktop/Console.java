package org.ulpgc.tarantino.desktop;

import com.fasterxml.jackson.databind.JsonNode;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

public final class Console implements AutoCloseable {
    private final Path home;
    private final Path bundle;
    private final GroupNetwork network;
    private final BenchmarkJobs jobs;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final ScheduledExecutorService reconciler = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().factory());
    private volatile String installation = "Pendiente de configuración";
    private volatile GroupRegistry.Group installed;
    private volatile boolean configured;
    private volatile boolean rolesPending;

    public Console(Path home,Path bundle,GroupNetwork network,BenchmarkJobs jobs) {
        this.home = home;
        this.bundle = bundle;
        this.network = network;
        this.jobs = jobs;
        configured = Files.exists(home.resolve("configured"));
        rolesPending = Files.exists(home.resolve("roles-pending"));
        reconciler.scheduleWithFixedDelay(this::reconcile,0,10,TimeUnit.SECONDS);
    }

    private GroupRegistry.Member me(GroupRegistry.Group group) {
        return group.members().stream().filter(m -> m.id().equals(network.id())).findFirst().orElseThrow();
    }

    private void reconcile() {
        if (!configured) return;
        try {
            var group = network.group();
            if (group == null || me(group).seat() == null) return;
            if (installed == null || !topology(installed).equals(topology(group))) {
                new NodeDeployment(bundle,home,group,me(group)).prepare(s -> installation=s);
                installed = group;
                installation = "Servicios configurados";
            }
            if (rolesPending && !"operator".equals(me(group).seat())) {
                synchronized (this) {
                    var latest = network.group();
                    var member = me(latest);
                    workers(latest,"/control/workers/"+member.seat()+"-w1/roles",Map.of("roles",member.roles()));
                    Files.deleteIfExists(home.resolve("roles-pending"));
                    rolesPending = false;
                }
            }
        } catch (Exception e) {
            installation = "Esperando · " + Objects.toString(e.getMessage(),e.getClass().getSimpleName());
        }
    }

    private static List<String> topology(GroupRegistry.Group group) {
        return group.members().stream().map(m -> m.id()+"/"+m.host()+"/"+m.seat()).sorted().toList();
    }

    private JsonNode workers(GroupRegistry.Group group,String path,Object body) throws Exception {
        Exception last = null;
        for (String seat : List.of("n1","n2")) {
            var gateway = group.seat(seat);
            if (gateway.isEmpty()) continue;
            try {
                var request = HttpRequest.newBuilder(URI.create("http://"+gateway.get().host()+":8081"+path)).timeout(Duration.ofSeconds(4));
                if (body != null) request.header("Content-Type","application/json").PUT(HttpRequest.BodyPublishers.ofString(TarantinoJson.write(body)));
                var response = http.send(request.build(),HttpResponse.BodyHandlers.ofString());
                if (response.statusCode()!=200) throw new IOException("Gateway HTTP " + response.statusCode());
                return TarantinoJson.mapper().readTree(response.body());
            } catch (IOException e) { last=e; }
        }
        throw new IOException("Gateway unavailable",last);
    }

    public Object read(String path,String value) throws Exception {
        if (path.equals("/state")) {
            var result = new LinkedHashMap<String,Object>();
            result.put("machine",network.id());
            result.put("nearby",network.nearby());
            result.put("invitation",network.invitation());
            result.put("installation",installation);
            result.put("configured",configured);
            result.put("group",network.group());
            result.put("jobs",jobs.list());
            result.put("packs",Campaign.PACKS);
            return result;
        }
        if (path.equals("/log")) return Map.of("text",jobs.tail(UUID.fromString(value)));
        if (path.equals("/workers")) return workers(Objects.requireNonNull(network.group()),"/control/workers",null);
        if (path.equals("/library") || path.equals("/book")) {
            var group = Objects.requireNonNull(network.group(),"Choose a group first");
            try (var library = new Library(NodeDeployment.mongoUri(group),home)) {
                int id = Integer.parseInt(value);
                if (id < 0 || (id==0 && path.equals("/book"))) throw new IllegalArgumentException("Invalid book");
                return path.equals("/library") ? library.list(id) : library.read(id);
            }
        }
        throw new NoSuchElementException("Unknown operation");
    }

    public synchronized Object change(String path,JsonNode input) throws Exception {
        return switch (path) {
            case "/configure" -> {
                Files.writeString(home.resolve("configured"),"1");
                configured = true;
                installation = "Equipo preparado para el alta";
                yield Map.of("configured",true);
            }
            case "/create" -> network.create(input.required("label").asText());
            case "/join" -> network.join(input.required("code").asText());
            case "/seat" -> network.assign(input.required("seat").asText(),List.of());
            case "/roles" -> {
                var member = me(network.group());
                if (member.seat()==null || member.seat().equals("operator")) throw new IllegalStateException("Select a worker seat first");
                var roles = List.of(TarantinoJson.mapper().treeToValue(input.required("roles"),String[].class));
                StateFiles.save(home.resolve("roles-pending"),roles);
                var group = network.assign(member.seat(),roles);
                rolesPending = true;
                yield group;
            }
            case "/preview", "/start" -> {
                var selection = TarantinoJson.mapper().treeToValue(input.required("selection"),Campaign.Selection.class);
                var group = network.group();
                if (group == null || !group.label().equals(input.required("target").asText()))
                    throw new IllegalStateException("Abre el panel del operador del clúster seleccionado");
                if (path.equals("/preview")) yield Map.of("cluster",group,"selection",selection,"steps",selection.arguments(),
                    "results","benchmarks/runs","course_jar",selection.courseClient());
                yield jobs.start(group,network.id(),selection,selection.courseClient() ? Path.of(input.required("jar").asText()) : null);
            }
            default -> throw new NoSuchElementException("Unknown operation");
        };
    }

    public void close() {
        reconciler.shutdownNow();
        network.close();
        http.close();
    }
}
