package org.ulpgc.tarantino.checks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.ServerSocket;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real Docker integration test for {@code cluster/gateway/Dockerfile} (nginx + consul-template) and
 * {@code cluster/consul/server.json} + {@code start-consul.sh} (hashicorp/consul:1.22.5), verifying
 * {@code nginx -t}, Consul registration, passing-to-critical membership transitions, {@code routing}
 * log lines with millisecond timestamps, JSON request logs and ports 80/8081 (SPEC 2.1 §4.8, §6.1, §12).
 */
class GatewayConsulDockerTest {

    private static final String CONSUL_IMAGE = "hashicorp/consul:1.22.5";
    private static final String NGINX_IMAGE = "nginx:1.27.5-alpine";
    private static final ObjectMapper MAPPER = TarantinoJson.mapper();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private static final String TIMESTAMP_MS_REGEX = "\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z";

    @TempDir
    Path tempDir;

    @Test
    void exercisesRealNginxConsulTemplateAndConsulLifecycle() throws Exception {
        String dockerBin = resolveDockerExecutable().map(Path::toString).orElse(null);
        Assumptions.assumeTrue(dockerBin != null && isDockerAvailable(dockerBin),
                "Docker daemon is unavailable; run on a Docker host or CI");

        Path repoRoot = RepositoryFiles.require("cluster/gateway/Dockerfile")
                .toAbsolutePath().normalize().getParent().getParent().getParent();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String network = "tarantino-gw-net-" + suffix;
        String imageTag = "tarantino-gateway-test:" + suffix;
        String consulName = "tarantino-consul-" + suffix;
        String backendName = "tarantino-backend-" + suffix;
        String gatewayName = "tarantino-gateway-" + suffix;
        Path consulConfigDir = repoRoot.resolve("target/gateway-consul-config-" + suffix);
        Path backendConf = repoRoot.resolve("target/gateway-backend-" + suffix + ".conf");
        int consulPort = availablePort();
        int publicPort = availablePort();
        int operationalPort = availablePort();

        try {
            runChecked(List.of(dockerBin, "network", "create", network), repoRoot);
            runChecked(List.of(dockerBin, "build", "-f", "cluster/gateway/Dockerfile", "-t", imageTag, "."), repoRoot);

            prepareConsulConfigDir(repoRoot.resolve("cluster/consul"), consulConfigDir);
            runChecked(List.of(
                    dockerBin, "create", "--name", consulName, "--network", network,
                    "-p", "127.0.0.1:" + consulPort + ":8500",
                    "-e", "CONSUL_ROLE=server",
                    "-e", "CONSUL_BOOTSTRAP_EXPECT=1",
                    "-e", "TARANTINO_NODE=test-n1",
                    "-e", "TARANTINO_ADVERTISE_HOST=127.0.0.1",
                    "-e", "CONSUL_BIND_HOST=0.0.0.0",
                    "--entrypoint", "/bin/sh",
                    CONSUL_IMAGE, "/consul/config/start-consul.sh"
            ), repoRoot);
            runChecked(List.of(dockerBin, "cp", consulConfigDir.toString() + "/.", consulName + ":/consul/config/"), repoRoot);
            runChecked(List.of(dockerBin, "start", consulName), repoRoot);
            waitForConsulLeader(dockerBin, consulName, consulPort);

            writeBackendConfig(backendConf);
            runChecked(List.of(dockerBin, "create", "--name", backendName, "--network", network, NGINX_IMAGE), repoRoot);
            runChecked(List.of(dockerBin, "cp", backendConf.toString(), backendName + ":/etc/nginx/nginx.conf"), repoRoot);
            runChecked(List.of(dockerBin, "start", backendName), repoRoot);
            String backendIp = containerIp(dockerBin, backendName);

            runChecked(List.of(
                    dockerBin, "run", "-d", "--name", gatewayName, "--network", network,
                    "-p", "127.0.0.1:" + publicPort + ":80",
                    "-p", "127.0.0.1:" + operationalPort + ":8081",
                    "-e", "TARANTINO_NODE=test-n1",
                    "-e", "TARANTINO_PUBLIC_PORT=80",
                    "-e", "TARANTINO_CONSUL=http://" + consulName + ":8500",
                    imageTag
            ), repoRoot);
            waitForGatewayPort(publicPort);

            runChecked(List.of(dockerBin, "exec", gatewayName, "nginx", "-t"), repoRoot);
            assertServiceUnavailableProblem(get("http://127.0.0.1:" + publicPort + "/search?q=pride"));
            for (String hiddenPath : List.of("/health", "/ready/query", "/internal/placement")) {
                assertNotFoundProblem(get("http://127.0.0.1:" + publicPort + hiddenPath));
            }
            assertNotFoundProblem(get("http://127.0.0.1:" + operationalPort + "/unknown"));

            int logOffsetBeforeRegister = dockerLogs(dockerBin, gatewayName).length();
            registerService(consulPort, "test-w1-query", "tarantino-query", backendIp, 7000, "/ready/query");
            registerService(consulPort, "test-w1", "tarantino-worker", backendIp, 7000, "/health");
            registerService(consulPort, "control-test", "tarantino-control", backendIp, 7004, "/health");

            Pattern activeRouting = Pattern.compile(
                    "^routing upstream=query_ready members=" + Pattern.quote(backendIp + ":7000")
                            + " at=" + TIMESTAMP_MS_REGEX + " gateway=test-n1$",
                    Pattern.MULTILINE);
            waitForGatewayLogMatchAfter(dockerBin, gatewayName, logOffsetBeforeRegister, activeRouting);
            runChecked(List.of(dockerBin, "exec", gatewayName, "nginx", "-t"), repoRoot);

            HttpResponse<String> docResponse = waitForStatus(
                    "http://127.0.0.1:" + publicPort + "/documents/pride+prejudice?ignored=1", 200, 10);
            String docRequestId = docResponse.headers().firstValue("X-Request-Id").orElse("");
            assertFalse(docRequestId.isBlank());
            JsonNode docBody = MAPPER.readTree(docResponse.body());
            String rewrittenUri = docBody.get("uri").asText();
            assertTrue(rewrittenUri.equals("/search?q=pride%2Bprejudice")
                            || rewrittenUri.equals("/search?q=pride+prejudice"),
                    "Unexpected rewritten URI: " + rewrittenUri);
            assertFalse(rewrittenUri.contains("ignored"), "Original query string must be dropped: " + rewrittenUri);
            assertEquals(docRequestId, docBody.get("request_id").asText());

            assertEquals(200, get("http://127.0.0.1:" + publicPort + "/search?q=pride").statusCode());
            assertEquals(200, get("http://127.0.0.1:" + publicPort + "/search/filters").statusCode());
            assertEquals(200, get("http://127.0.0.1:" + publicPort + "/books/1342").statusCode());

            HttpResponse<String> ingestResp = waitForStatus(
                    "http://127.0.0.1:" + operationalPort + "/ingest/list", 200, 10);
            assertEquals(7000, MAPPER.readTree(ingestResp.body()).get("port").asInt());
            assertEquals(200, get("http://127.0.0.1:" + operationalPort + "/index/status").statusCode());
            HttpResponse<String> controlResp = waitForStatus(
                    "http://127.0.0.1:" + operationalPort + "/control/workers", 200, 10);
            assertEquals(7004, MAPPER.readTree(controlResp.body()).get("port").asInt());

            assertJsonAccessLogRecorded(dockerBin, gatewayName, docRequestId, "/documents/pride+prejudice?ignored=1", 200);

            int logOffsetBeforeUnready = dockerLogs(dockerBin, gatewayName).length();
            runChecked(List.of(dockerBin, "exec", backendName, "touch", "/tmp/unready"), repoRoot);
            Pattern emptyRouting = Pattern.compile(
                    "^routing upstream=query_ready members=- at=" + TIMESTAMP_MS_REGEX + " gateway=test-n1$",
                    Pattern.MULTILINE);
            waitForGatewayLogMatchAfter(dockerBin, gatewayName, logOffsetBeforeUnready, emptyRouting);
            HttpResponse<String> unreadyResponse = waitForStatus(
                    "http://127.0.0.1:" + publicPort + "/search?q=pride", 503, 10);
            assertServiceUnavailableProblem(unreadyResponse);
            String unreadyRequestId = unreadyResponse.headers().firstValue("X-Request-Id").orElse("");
            assertJsonAccessLogRecorded(dockerBin, gatewayName, unreadyRequestId, "/search?q=pride", 503);
        } finally {
            runQuietly(List.of(dockerBin, "rm", "-f", gatewayName, backendName, consulName));
            runQuietly(List.of(dockerBin, "network", "rm", network));
            runQuietly(List.of(dockerBin, "rmi", "-f", imageTag));
            Files.deleteIfExists(backendConf);
            deleteTree(consulConfigDir);
        }
    }

    private static void prepareConsulConfigDir(Path sourceDir, Path dir) throws IOException {
        Files.createDirectories(dir);
        for (String name : List.of("server.json", "client.json", "start-consul.sh")) {
            String content = Files.readString(sourceDir.resolve(name), StandardCharsets.UTF_8)
                    .replace("\r\n", "\n").replace("\r", "\n");
            Path target = dir.resolve(name);
            Files.writeString(target, content, StandardCharsets.UTF_8);
            if (name.endsWith(".sh")) {
                target.toFile().setExecutable(true);
            }
        }
    }

    private static void writeBackendConfig(Path file) throws IOException {
        String conf = """
                events {}
                http {
                    server {
                        listen 7000;
                        default_type application/json;
                        location = /health {
                            return 200 '{"status":"UP"}';
                        }
                        location = /ready/query {
                            if (-f /tmp/unready) {
                                return 503 '{"ready":false,"reasons":["loading"]}';
                            }
                            return 200 '{"ready":true,"reasons":[]}';
                        }
                        location / {
                            return 200 '{"uri":"$request_uri","request_id":"$http_x_request_id","port":7000}';
                        }
                    }
                    server {
                        listen 7004;
                        default_type application/json;
                        location = /health {
                            return 200 '{"status":"UP"}';
                        }
                        location / {
                            return 200 '{"uri":"$request_uri","request_id":"$http_x_request_id","port":7004}';
                        }
                    }
                }
                """;
        Files.writeString(file, conf, StandardCharsets.UTF_8);
    }

    private static void deleteTree(Path directory) throws IOException {
        if (!Files.exists(directory)) return;
        try (var paths = Files.walk(directory)) {
            for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }

    private static void registerService(int consulPort, String id, String name, String address, int port, String checkPath)
            throws IOException, InterruptedException {
        String payload = "{\"ID\":\"" + id + "\",\"Name\":\"" + name + "\",\"Address\":\"" + address
                + "\",\"Port\":" + port + ",\"Check\":{\"HTTP\":\"http://" + address + ":" + port + checkPath
                + "\",\"Method\":\"GET\",\"Interval\":\"1s\",\"Timeout\":\"1s\"}}";
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + consulPort + "/v1/agent/service/register"))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(payload))
                .build();
        HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), "Failed to register service " + name + ": " + response.body());
    }

    private static void waitForConsulLeader(String dockerBin, String containerName, int consulPort)
            throws IOException, InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            try {
                HttpResponse<String> response = get("http://127.0.0.1:" + consulPort + "/v1/status/leader");
                if (response.statusCode() == 200 && response.body().trim().length() > 2) {
                    return;
                }
            } catch (IOException ignored) {
            }
            Thread.sleep(250);
        }
        throw new AssertionError("Consul server did not elect a leader within 20s. Container logs:\n"
                + dockerLogs(dockerBin, containerName));
    }

    private static void waitForGatewayPort(int publicPort) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() < deadline) {
            try {
                HttpResponse<String> response = get("http://127.0.0.1:" + publicPort + "/health");
                if (response.statusCode() == 404) {
                    return;
                }
            } catch (IOException ignored) {
            }
            Thread.sleep(250);
        }
        throw new AssertionError("Gateway public port did not become reachable within 15s");
    }

    static boolean matchesAfterOffset(String logs, int startOffset, Pattern expected) {
        String tail = logs.length() >= startOffset ? logs.substring(startOffset) : "";
        return expected.matcher(tail).find();
    }

    private static void waitForGatewayLogMatchAfter(String dockerBin, String gatewayName, int startOffset, Pattern expected)
            throws IOException, InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
        String tail = "";
        while (System.nanoTime() < deadline) {
            String logs = dockerLogs(dockerBin, gatewayName);
            tail = logs.length() >= startOffset ? logs.substring(startOffset) : "";
            if (matchesAfterOffset(logs, startOffset, expected)) {
                return;
            }
            Thread.sleep(300);
        }
        throw new AssertionError("Expected gateway log pattern " + expected + " after offset " + startOffset
                + " not seen in logs:\n" + tail);
    }

    private static void assertJsonAccessLogRecorded(
            String dockerBin, String gatewayName, String requestId, String expectedUri, int expectedStatus)
            throws IOException, InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        String logs = "";
        JsonNode matched = null;
        while (System.nanoTime() < deadline && matched == null) {
            logs = dockerLogs(dockerBin, gatewayName);
            for (String line : logs.split("\\R")) {
                String trimmed = line.trim();
                if (trimmed.startsWith("{") && trimmed.contains(requestId)) {
                    matched = MAPPER.readTree(trimmed);
                    break;
                }
            }
            if (matched == null) {
                Thread.sleep(200);
            }
        }
        assertNotNull(matched, "Expected JSON access log line for request_id " + requestId + " in:\n" + logs);
        Set<String> keys = new LinkedHashSet<>();
        Iterator<String> fieldNames = matched.fieldNames();
        while (fieldNames.hasNext()) {
            keys.add(fieldNames.next());
        }
        assertEquals(Set.of(
                "time", "request_id", "method", "uri", "status",
                "upstream_addr", "upstream_status", "request_time", "upstream_response_time"), keys);
        assertEquals(expectedUri, matched.get("uri").asText());
        assertEquals(expectedStatus, matched.get("status").asInt());
    }

    private static void assertServiceUnavailableProblem(HttpResponse<String> response) throws IOException {
        assertEquals(503, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith("application/problem+json"));
        assertEquals("5", response.headers().firstValue("Retry-After").orElse(""));
        assertFalse(response.headers().firstValue("X-Request-Id").orElse("").isBlank());
        JsonNode body = MAPPER.readTree(response.body());
        assertEquals(503, body.get("status").asInt());
        assertEquals("DEPENDENCY_UNAVAILABLE", body.get("code").asText());
    }

    private static void assertNotFoundProblem(HttpResponse<String> response) throws IOException {
        assertEquals(404, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith("application/problem+json"));
        assertFalse(response.headers().firstValue("X-Request-Id").orElse("").isBlank());
        JsonNode body = MAPPER.readTree(response.body());
        assertEquals(404, body.get("status").asInt());
        assertFalse(body.has("code"));
    }

    private static HttpResponse<String> waitForStatus(String url, int expectedStatus, int timeoutSeconds)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        HttpResponse<String> lastResponse = null;
        while (System.nanoTime() < deadline) {
            try {
                lastResponse = get(url);
                if (lastResponse.statusCode() == expectedStatus) {
                    return lastResponse;
                }
            } catch (IOException ignored) {
            }
            Thread.sleep(200);
        }
        int actual = lastResponse == null ? -1 : lastResponse.statusCode();
        throw new AssertionError("Expected HTTP " + expectedStatus + " from " + url + " within "
                + timeoutSeconds + "s, last status was " + actual);
    }

    private static HttpResponse<String> get(String url) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static int availablePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 0, java.net.InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    private static String containerIp(String dockerBin, String containerName) throws IOException, InterruptedException {
        String ip = runChecked(List.of(
                dockerBin, "inspect", "-f", "{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}", containerName), null).trim();
        assertFalse(ip.isBlank(), "Could not resolve IP for container " + containerName);
        return ip;
    }

    private static String dockerLogs(String dockerBin, String containerName) throws IOException, InterruptedException {
        return runChecked(List.of(dockerBin, "logs", containerName), null);
    }

    private static Optional<Path> resolveDockerExecutable() {
        boolean isWindows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        List<String> binaryNames = isWindows ? List.of("docker.exe", "docker") : List.of("docker");
        List<Path> searchDirs = new ArrayList<>();
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null && !pathEnv.isBlank()) {
            for (String entry : pathEnv.split(Pattern.quote(File.pathSeparator))) {
                if (!entry.isBlank()) {
                    searchDirs.add(Path.of(entry));
                }
            }
        }
        if (!isWindows) {
            searchDirs.add(Path.of("/usr/bin"));
            searchDirs.add(Path.of("/usr/local/bin"));
        }
        for (Path dir : searchDirs) {
            for (String binary : binaryNames) {
                Path candidate = dir.resolve(binary).toAbsolutePath().normalize();
                if (Files.isRegularFile(candidate) && Files.isExecutable(candidate)) {
                    return Optional.of(candidate);
                }
            }
        }
        return Optional.empty();
    }

    private static boolean isDockerAvailable(String dockerBin) {
        try {
            Process process = new ProcessBuilder(List.of(dockerBin, "info"))
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            boolean finished = process.waitFor(15, TimeUnit.SECONDS);
            return finished && process.exitValue() == 0;
        } catch (IOException | InterruptedException ignored) {
            return false;
        }
    }

    private static String runChecked(List<String> command, Path workDir) throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(new ArrayList<>(command));
        if (workDir != null) {
            builder.directory(workDir.toFile());
        }
        builder.redirectErrorStream(true);
        Process process = builder.start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int exitCode = process.waitFor();
        assertEquals(0, exitCode, "Command failed (" + String.join(" ", command) + "):\n" + output);
        return output;
    }

    private static void runQuietly(List<String> command) {
        try {
            Process process = new ProcessBuilder(command)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            process.waitFor(10, TimeUnit.SECONDS);
        } catch (IOException | InterruptedException ignored) {
        }
    }
}
