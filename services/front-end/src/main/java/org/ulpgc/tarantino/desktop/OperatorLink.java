package org.ulpgc.tarantino.desktop;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.util.*;

/** Pairs consoles explicitly. LAN discovery and group invitations do not grant benchmark control. */
public final class OperatorLink implements AutoCloseable {
    public interface Operation { Object run(String name, JsonNode args) throws Exception; }
    public record Pair(GroupNetwork.Address address,String secret) {}
    private record Keys(String secret) {}
    private final Path home;
    private final GroupNetwork network;
    private final String secret;
    private final Map<String,Instant> nonces = new HashMap<>();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    public OperatorLink(Path home,GroupNetwork network,Operation handler) throws IOException {
        this.home = home;
        this.network = network;
        Path key = home.resolve("operator-key.json");
        if (!Files.exists(key)) StateFiles.save(key,new Keys(UUID.randomUUID().toString()));
        secret = StateFiles.read(key,Keys.class).secret();
        network.operatorHandler(exchange -> receive(exchange,handler));
    }

    public String code(GroupRegistry.Group group) {
        return group != null && group.seat("operator").map(GroupRegistry.Member::id).filter(network.id()::equals).isPresent()
            ? network.endpoint(group.id()).code(secret) : "";
    }

    private Path file(String label) {
        if (!Set.of("A","B").contains(label)) throw new IllegalArgumentException("Invalid group label");
        return home.resolve("operator-"+label+".json");
    }

    public void pair(String label,String code) throws Exception {
        var address = GroupNetwork.Address.parse(code);
        var pair = new Pair(address,UUID.fromString(code.strip().split("/")[2]).toString());
        var group = call(pair,"group",TarantinoJson.mapper().createObjectNode());
        if (!group.path("label").asText().equals(label)) throw new IOException("El código corresponde a otro clúster");
        StateFiles.save(file(label),pair);
    }

    public boolean paired(String label) { return Files.isRegularFile(file(label)); }

    public JsonNode remote(String label,String operation,JsonNode input) throws Exception {
        if (!paired(label)) throw new IllegalStateException("Vincula el operador del clúster "+label);
        return call(StateFiles.read(file(label),Pair.class),operation,input);
    }

    private static String signature(String key, String payload) throws GeneralSecurityException {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    }

    private static void verify(String expected,String received) {
        if (received==null || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),received.getBytes(StandardCharsets.US_ASCII)))
            throw new SecurityException("Invalid operator signature");
    }

    private JsonNode call(Pair pair,String operation,JsonNode input) throws Exception {
        String nonce = UUID.randomUUID().toString();
        String body = TarantinoJson.write(Map.of("group",pair.address().groupId(),"nonce",nonce,"at",Instant.now().getEpochSecond(),"op",operation,"args",input));
        var request = HttpRequest.newBuilder(pair.address().uri("/operator")).timeout(Duration.ofSeconds(12))
            .header("Content-Type","application/json").header("X-Signature",signature(pair.secret(),body))
            .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        var result = http.send(request,HttpResponse.BodyHandlers.ofString());
        verify(signature(pair.secret(),nonce+"\n"+result.body()),result.headers().firstValue("X-Signature").orElse(null));
        var data = TarantinoJson.mapper().readTree(result.body());
        if (result.statusCode()!=200) throw new IOException(data.path("error").asText());
        return data;
    }

    private synchronized void acceptNonce(String nonce,long epoch) {
        var now = Instant.now();
        nonces.values().removeIf(t -> t.isBefore(now));
        if (Duration.between(Instant.ofEpochSecond(epoch),now).abs().compareTo(Duration.ofMinutes(2))>0 ||
            nonces.putIfAbsent(UUID.fromString(nonce).toString(),now.plusSeconds(245))!=null)
            throw new SecurityException("Expired or repeated operator request");
    }

    private void receive(HttpExchange exchange,Operation handler) throws IOException {
        try(exchange) {
            String nonce = null;
            int status = 200;
            Object result;
            try {
                if (!exchange.getRequestURI().getPath().equals("/operator") || !"POST".equals(exchange.getRequestMethod()))
                    throw new SecurityException("Expected operator POST");
                byte[] bytes = exchange.getRequestBody().readNBytes(16385);
                if (bytes.length>16384) throw new IllegalArgumentException("Request too large");
                String body = new String(bytes,StandardCharsets.UTF_8);
                verify(signature(secret,body),exchange.getRequestHeaders().getFirst("X-Signature"));
                JsonNode request = TarantinoJson.mapper().readTree(body);
                String requestNonce = request.required("nonce").asText();
                acceptNonce(requestNonce,request.required("at").asLong());
                nonce = requestNonce;
                var group = network.group();
                if (code(group).isEmpty() || !group.id().toString().equals(request.required("group").asText()))
                    throw new SecurityException("Machine is not the selected group's operator");
                result = handler.run(request.required("op").asText(),request.required("args"));
            } catch (Exception e) {
                status = e instanceof SecurityException ? 403 : 409;
                result = Map.of("error",Objects.toString(e.getMessage(),"Operator unavailable"));
            }
            String json = TarantinoJson.write(result);
            if (nonce != null) {
                try { exchange.getResponseHeaders().set("X-Signature",signature(secret,nonce+"\n"+json)); }
                catch (GeneralSecurityException e) { throw new IOException(e); }
            }
            byte[] data = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type","application/json");
            exchange.sendResponseHeaders(status,data.length);
            exchange.getResponseBody().write(data);
        }
    }

    public void close() { http.close(); }
}
