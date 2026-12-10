package org.ulpgc.tarantino.desktop;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.*;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Executors;

public final class GroupNetwork implements AutoCloseable {
    public record Identity(UUID id, String key) {}
    public record Address(String host, int port, UUID groupId) {
        public Address {
            if (host == null || !host.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}") || port < 1 || port > 65535)
                throw new IllegalArgumentException("Expected an IPv4 address and port");
        }
        public URI uri(String path) { return URI.create("http://" + host + ":" + port + path); }
        public String code(String invitation) { return host + ":" + port + "/" + groupId + "/" + invitation; }
        public static Address parse(String code) {
            String[] parts = code.trim().split("[:/]");
            if (parts.length != 4) throw new IllegalArgumentException("Invalid invitation");
            return new Address(parts[0], Integer.parseInt(parts[1]), UUID.fromString(parts[2]));
        }
    }

    private final Path home;
    private final Identity identity;
    private final GroupRegistry registry;
    private final String host;
    private final HttpServer peer;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final Discovery discovery;
    private String shortInvitation=UUID.randomUUID().toString();
    private long invitationExpires=System.nanoTime()+Duration.ofMinutes(2).toNanos();
    private volatile Address current;

    public GroupNetwork(Path home, String host, int port) throws IOException {
        this.home = home;
        this.host = host;
        registry = new GroupRegistry(home);
        Path identityFile = home.resolve("machine.json");
        if (!Files.exists(identityFile)) StateFiles.save(identityFile, new Identity(UUID.randomUUID(), UUID.randomUUID().toString()));
        identity = StateFiles.read(identityFile, Identity.class);
        if (Files.exists(home.resolve("membership.json"))) current = StateFiles.read(home.resolve("membership.json"), Address.class);
        peer = HttpServer.create(new InetSocketAddress(host, port), 16);
        peer.createContext("/group", this::serve);
        peer.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        peer.start();
        discovery = new Discovery(this::announcement);
    }

    public UUID id() { return identity.id(); }
    public Address endpoint(UUID groupId) { return new Address(host,peer.getAddress().getPort(),groupId); }
    public void operatorHandler(HttpHandler handler) { peer.createContext("/operator",handler); }
    public List<Discovery.Entry> nearby() { return discovery.nearby(); }
    public String invitation() {
        return registry.group() == null ? "" : localAddress().code(registry.invitation());
    }
    private Address localAddress() {
        return new Address(host, peer.getAddress().getPort(), registry.group().id());
    }
    private synchronized Discovery.Entry announcement() {
        var group = registry.group();
        if (System.nanoTime()-invitationExpires>=0) {
            shortInvitation=UUID.randomUUID().toString();
            invitationExpires=System.nanoTime()+Duration.ofMinutes(2).toNanos();
        }
        return group == null ? null : new Discovery.Entry(localAddress(),group,group.members().size()<5 ? shortInvitation : null);
    }
    private GroupRegistry.Member machine() throws UnknownHostException {
        return new GroupRegistry.Member(identity.id(), InetAddress.getLocalHost().getHostName(), host, null, List.of());
    }

    public synchronized GroupRegistry.Group create(String label) throws IOException {
        if (current != null && registry.group() == null) throw new IllegalStateException("Already joined another group");
        if (current==null && nearby().stream().anyMatch(e->e.group().label().equals(label)))
            throw new IllegalStateException("Ya existe un grupo "+label+" en la red");
        var group = registry.create(label, machine(), identity.key());
        remember(localAddress());
        return group;
    }

    public synchronized GroupRegistry.Group join(String code) throws Exception {
        if (!code.contains("/")) {
            String[] parts=code.strip().split(":");
            if (parts.length>2) throw new IllegalArgumentException("Expected an IPv4 address");
            var peer=new Address(parts[0],parts.length==2?Integer.parseInt(parts[1]):41752,UUID.randomUUID());
            var response=http.send(HttpRequest.newBuilder(peer.uri("/group/offer")).timeout(Duration.ofSeconds(4)).GET().build(),HttpResponse.BodyHandlers.ofString());
            if (response.statusCode()!=200) throw new IOException("No hay una invitación en esa dirección");
            var entry=TarantinoJson.read(response.body(),Discovery.Entry.class);
            if (entry.enrollment()==null) throw new IllegalStateException("El grupo está completo");
            code=new Address(peer.host(),peer.port(),entry.group().id()).code(entry.enrollment());
        }
        Address address = Address.parse(code);
        if (current != null && !current.equals(address)) throw new IllegalStateException("Already joined another group");
        if (address.equals(current)) return group();
        var data = Map.of("member",machine(),"key",identity.key(),"group",address.groupId(),"invitation",code.trim().split("/")[2]);
        var group = request(address, "/group/join", data);
        remember(address);
        return group;
    }

    private void remember(Address address) throws IOException {
        StateFiles.save(home.resolve("membership.json"), address);
        current = address;
    }

    public GroupRegistry.Group group() throws Exception {
        if (registry.group() != null) return registry.group();
        Address address = current;
        if (address == null) return null;
        return request(address, "/group", null);
    }

    public GroupRegistry.Group assign(String seat, List<String> roles) throws Exception {
        if (current == null) throw new IllegalStateException("Join a group first");
        return request(current, "/group/assign", Map.of("id", id(), "key",identity.key(),"group",current.groupId(),"seat",seat,"roles",roles));
    }

    private GroupRegistry.Group request(Address address, String path, Object body) throws Exception {
        var builder = HttpRequest.newBuilder(address.uri(path)).timeout(Duration.ofSeconds(6));
        if (body != null) builder.header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(TarantinoJson.write(body)));
        var response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) throw new IOException("Group: " + response.body());
        var group = TarantinoJson.read(response.body(), GroupRegistry.Group.class);
        if (!address.groupId().equals(group.id())) throw new IOException("Group identity changed");
        return group;
    }

    private void serve(HttpExchange exchange) throws IOException {
        try (exchange) {
            int status = 200;
            String answer;
            try {
                var group = registry.group();
                if (group == null) throw new IllegalStateException("No group on this machine");
                String path = exchange.getRequestURI().getPath();
                if (path.equals("/group") && exchange.getRequestMethod().equals("GET")) answer = TarantinoJson.write(group);
                else if (path.equals("/group/offer") && exchange.getRequestMethod().equals("GET")) answer=TarantinoJson.write(announcement());
                else {
                    if (!exchange.getRequestMethod().equals("POST") || !"application/json".equals(exchange.getRequestHeaders().getFirst("Content-Type")))
                        throw new IllegalArgumentException("Expected JSON POST");
                    byte[] bytes = exchange.getRequestBody().readNBytes(8193);
                    if (bytes.length > 8192) throw new IllegalArgumentException("Request too large");
                    JsonNode input = TarantinoJson.mapper().readTree(bytes);
                    UUID groupId = UUID.fromString(input.required("group").asText());
                    String key = UUID.fromString(input.required("key").asText()).toString();
                    if (path.equals("/group/join")) {
                        var member = TarantinoJson.mapper().treeToValue(input.required("member"), GroupRegistry.Member.class);
                        if (member.id() == null || member.name() == null || member.name().length() > 128) throw new IllegalArgumentException("Invalid member");
                        member = new GroupRegistry.Member(member.id(), member.name(), exchange.getRemoteAddress().getAddress().getHostAddress(),null,List.of());
                        var offer=announcement();
                        String supplied=input.required("invitation").asText();
                        String invite=supplied.equals(offer.enrollment()) ? registry.invitation() : supplied;
                        group = registry.join(groupId,invite,member,key);
                    } else if (path.equals("/group/assign")) {
                        group = registry.assign(groupId,UUID.fromString(input.required("id").asText()),key,input.required("seat").asText(),
                            List.of(TarantinoJson.mapper().treeToValue(input.required("roles"), String[].class)));
                    } else throw new IllegalArgumentException("Unknown group operation");
                    answer = TarantinoJson.write(group);
                }
            } catch (Exception e) {
                status = e instanceof SecurityException ? 403 : e instanceof IllegalStateException ? 409 : 400;
                answer = Objects.toString(e.getMessage(),"Invalid request");
            }
            byte[] data = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type",status == 200 ? "application/json" : "text/plain; charset=utf-8");
            exchange.sendResponseHeaders(status,data.length);
            exchange.getResponseBody().write(data);
        }
    }

    public static String lanAddress() throws SocketException {
        for (var adapter : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!adapter.isUp() || adapter.isLoopback()) continue;
            for (var addr : Collections.list(adapter.getInetAddresses()))
                if (addr instanceof Inet4Address && addr.isSiteLocalAddress()) return addr.getHostAddress();
        }
        return "127.0.0.1";
    }

    public void close() {
        discovery.close();
        peer.stop(0);
        http.close();
    }
}
