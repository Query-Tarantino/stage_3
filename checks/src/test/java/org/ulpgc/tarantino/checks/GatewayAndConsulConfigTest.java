package org.ulpgc.tarantino.checks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the gateway and Consul configuration files, templates, shell scripts and CI ShellCheck wiring
 * against SPEC 2.1 §2.4, §4.7, §4.8, §6.1, §6.6, §12.1 and §12.3.
 */
class GatewayAndConsulConfigTest {

    private static final ObjectMapper MAPPER = TarantinoJson.mapper();
    private static final Pattern PRIVATE_IP_PATTERN = Pattern.compile("\\b10\\.\\d+\\.\\d+\\.\\d+\\b|\\b192\\.168\\.");
    private static final Pattern TEMPLATE_OPEN_PATTERN = Pattern.compile("\\{\\{-?\\s*(if|with|range)\\b");
    private static final Pattern TEMPLATE_END_PATTERN = Pattern.compile("\\{\\{-?\\s*end\\s*-?\\}\\}");
    private static final Pattern LOG_FORMAT_PATTERN = Pattern.compile("log_format\\s+tarantino_json\\s+escape=json\\s+'([^']+)';");
    private static final Pattern PROBLEM_RETURN_PATTERN = Pattern.compile("return\\s+(404|503)\\s+'([^']+)';");
    private static final Pattern ROUTING_LINE_MS_PATTERN = Pattern.compile(
            "^routing upstream=query_ready members=([^\\s]+) at=\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z gateway=n1$");

    @TempDir
    Path tempDir;

    @Test
    void validatesConsulServerAndClientConfigurationsAndAbsenceOfStaticServiceTemplates() throws IOException {
        Path consulDir = RepositoryFiles.require("cluster/consul");
        assertFalse(Files.exists(consulDir.resolve("services")),
                "Static service templates must not exist because workers and control self-register (SPEC §12.1)");

        String serverRaw = Files.readString(consulDir.resolve("server.json"));
        String clientRaw = Files.readString(consulDir.resolve("client.json"));
        JsonNode server = MAPPER.readTree(serverRaw);
        JsonNode client = MAPPER.readTree(clientRaw);

        assertEquals("tarantino", server.get("datacenter").asText());
        assertTrue(server.get("server").asBoolean());
        assertEquals(3, server.get("bootstrap_expect").asInt());
        assertEquals("0.0.0.0", server.get("client_addr").asText());
        assertEquals(8500, server.get("ports").get("http").asInt());
        assertEquals(8300, server.get("ports").get("server").asInt());
        assertEquals(8301, server.get("ports").get("serf_lan").asInt());
        assertEquals(8302, server.get("ports").get("serf_wan").asInt());
        assertTrue(server.get("disable_update_check").asBoolean());
        assertTrue(server.get("disable_remote_exec").asBoolean());
        assertFalse(server.get("enable_local_script_checks").asBoolean());

        assertEquals("tarantino", client.get("datacenter").asText());
        assertFalse(client.get("server").asBoolean());
        assertEquals("127.0.0.1", client.get("client_addr").asText());
        assertEquals(8500, client.get("ports").get("http").asInt());
        assertEquals(8301, client.get("ports").get("serf_lan").asInt());
        assertEquals(-1, client.get("ports").get("serf_wan").asInt());
        assertTrue(client.get("disable_update_check").asBoolean());
        assertTrue(client.get("disable_remote_exec").asBoolean());
        assertFalse(client.get("enable_local_script_checks").asBoolean());

        for (Map.Entry<String, JsonNode> entry : Map.of("server.json", server, "client.json", client).entrySet()) {
            JsonNode config = entry.getValue();
            assertFalse(config.has("bind_addr"), entry.getKey() + " must not hardcode bind_addr");
            assertFalse(config.has("advertise_addr"), entry.getKey() + " must not hardcode advertise_addr");
            assertFalse(config.has("retry_join"), entry.getKey() + " must not hardcode retry_join");
        }
        assertFalse(PRIVATE_IP_PATTERN.matcher(serverRaw).find(), "server.json must not contain lab IPs");
        assertFalse(PRIVATE_IP_PATTERN.matcher(clientRaw).find(), "client.json must not contain lab IPs");
    }

    @Test
    void validatesGatewayDockerfileConsulTemplateAndUpstreamsTemplate() throws IOException {
        Path gatewayDir = RepositoryFiles.require("cluster/gateway");
        String dockerfile = Files.readString(gatewayDir.resolve("Dockerfile"));
        assertTrue(dockerfile.contains("FROM hashicorp/consul-template:0.41.4 AS consul-template"));
        assertTrue(dockerfile.contains("FROM nginx:1.27.5-alpine"));
        assertTrue(dockerfile.contains("apk add --no-cache coreutils"));
        assertFalse(dockerfile.contains(":latest"));
        assertTrue(dockerfile.contains("ENTRYPOINT [\"/usr/local/bin/gateway-entrypoint.sh\"]"));

        String dockerignore = Files.readString(gatewayDir.resolve("Dockerfile.dockerignore"));
        for (String requiredRule : List.of(
                "!cluster", "!cluster/gateway",
                "!cluster/gateway/nginx.conf",
                "!cluster/gateway/upstreams.ctmpl",
                "!cluster/gateway/consul-template.hcl",
                "!cluster/gateway/reload.sh",
                "!cluster/gateway/entrypoint.sh")) {
            assertTrue(dockerignore.contains(requiredRule), "Missing Dockerfile.dockerignore rule: " + requiredRule);
        }

        String hcl = Files.readString(gatewayDir.resolve("consul-template.hcl"));
        assertTrue(hcl.contains("min = \"0s\"") && hcl.contains("max = \"0s\""));
        assertTrue(hcl.contains("source = \"/etc/consul-template/upstreams.ctmpl\""));
        assertTrue(hcl.contains("destination = \"/etc/nginx/conf.d/upstreams.conf\""));
        assertTrue(hcl.contains("/usr/local/bin/gateway-reload.sh"));

        String template = Files.readString(gatewayDir.resolve("upstreams.ctmpl"));
        assertEquals(countMatches(TEMPLATE_OPEN_PATTERN, template), countMatches(TEMPLATE_END_PATTERN, template),
                "Go template blocks in upstreams.ctmpl must be balanced");
        assertTrue(template.contains("env \"TARANTINO_ROUTING\""));
        assertTrue(template.contains("%s|passing"));
        assertTrue(template.contains("\"tarantino-worker|passing\""));
        assertTrue(template.contains("\"tarantino-control|passing\""));
        for (String upstream : List.of("query_ready", "workers", "control")) {
            assertTrue(template.contains("zone " + upstream + " 64k;"));
        }
        assertEquals(3, countOccurrences(template, "server 127.0.0.1:1 down;"));
        assertEquals(3, countOccurrences(template, "max_fails=1 fail_timeout=10s;"));
        assertEquals(3, countOccurrences(template, "keepalive 32;"));
        assertEquals(3, countOccurrences(template, "keepalive_timeout 20s;"));

        String entrypoint = Files.readString(gatewayDir.resolve("entrypoint.sh"));
        assertEquals(3, countOccurrences(entrypoint, "keepalive 32;"));
        assertEquals(3, countOccurrences(entrypoint, "keepalive_timeout 20s;"));
    }

    @Test
    void validatesNginxConfDirectivesJsonLogFormatAndProblemDetails() throws IOException {
        String conf = Files.readString(RepositoryFiles.require("cluster/gateway/nginx.conf"));
        assertBalancedBraces(conf, "nginx.conf");

        List<String> requiredDirectives = List.of(
                "worker_processes auto;",
                "error_log /dev/stderr warn;",
                "access_log /proc/1/fd/1 tarantino_json;",
                "proxy_http_version 1.1;",
                "proxy_set_header Connection \"\";",
                "proxy_connect_timeout 1s;",
                "proxy_read_timeout 7s;",
                "proxy_cache off;",
                "proxy_ignore_client_abort off;",
                "proxy_intercept_errors off;",
                "proxy_set_header X-Request-Id $request_id;",
                "proxy_hide_header X-Request-Id;",
                "include /etc/nginx/conf.d/upstreams.conf;",
                "include /etc/nginx/conf.d/public-listen.conf;",
                "include /etc/nginx/conf.d/public-retry.conf;",
                "rewrite ^/documents/(.*)$ /search?q=$1? break;",
                "location = /search {",
                "location = /search/filters {",
                "location /books/ {",
                "listen 8081;",
                "proxy_next_upstream off;",
                "location /ingest/ {",
                "location /index/ {",
                "location /control/ {",
                "error_page 502 504 =503 @dependency_unavailable;",
                "add_header Retry-After 5 always;",
                "add_header X-Request-Id $request_id always;"
        );
        for (String directive : requiredDirectives) {
            assertTrue(conf.contains(directive), "Missing nginx directive: " + directive);
        }
        for (String forbiddenRoute : List.of("/health", "/ready/query", "/internal/")) {
            assertFalse(conf.contains(forbiddenRoute), "Non-public route must not appear in nginx.conf: " + forbiddenRoute);
        }

        Matcher logMatcher = LOG_FORMAT_PATTERN.matcher(conf);
        assertTrue(logMatcher.find(), "tarantino_json log_format must be declared");
        String sampleLog = logMatcher.group(1)
                .replace("$msec", "1763719500.250")
                .replace("$request_id", "req-abc")
                .replace("$request_method", "GET")
                .replace("$request_uri", "/documents/pride+prejudice")
                .replace("$status", "200")
                .replace("$upstream_addr", "10.0.0.11:7000")
                .replace("$upstream_status", "200")
                .replace("$request_time", "0.012")
                .replace("$upstream_response_time", "0.011");
        JsonNode parsedLog = MAPPER.readTree(sampleLog);
        Set<String> keys = new LinkedHashSet<>();
        Iterator<String> fieldNames = parsedLog.fieldNames();
        while (fieldNames.hasNext()) {
            keys.add(fieldNames.next());
        }
        assertEquals(Set.of(
                "time", "request_id", "method", "uri", "status",
                "upstream_addr", "upstream_status", "request_time", "upstream_response_time"), keys);

        Matcher problemMatcher = PROBLEM_RETURN_PATTERN.matcher(conf);
        int problemCount = 0;
        while (problemMatcher.find()) {
            problemCount++;
            int statusCode = Integer.parseInt(problemMatcher.group(1));
            JsonNode problem = MAPPER.readTree(problemMatcher.group(2));
            assertEquals("about:blank", problem.get("type").asText());
            assertEquals(statusCode, problem.get("status").asInt());
            if (statusCode == 503) {
                assertEquals("DEPENDENCY_UNAVAILABLE", problem.get("code").asText());
            } else {
                assertFalse(problem.has("code"), "404 unknown route must omit code per SPEC §6.6");
            }
        }
        assertEquals(4, problemCount, "Expected two 404 and two 503 Problem Details returns across both server blocks");
    }

    @Test
    void validatesGatewayAndConsulShellScriptsSyntaxAndRuntimeBehavior() throws IOException, InterruptedException {
        Path sh = findPosixShell();
        Path scriptsDir = tempDir.resolve("scripts");
        Files.createDirectories(scriptsDir);

        Path entrypointScript = copyNormalizedScript(RepositoryFiles.require("cluster/gateway/entrypoint.sh"), scriptsDir.resolve("entrypoint.sh"));
        Path reloadScript = copyNormalizedScript(RepositoryFiles.require("cluster/gateway/reload.sh"), scriptsDir.resolve("reload.sh"));
        Path startConsulScript = copyNormalizedScript(RepositoryFiles.require("cluster/consul/start-consul.sh"), scriptsDir.resolve("start-consul.sh"));

        String startConsulText = Files.readString(startConsulScript);
        assertFalse(startConsulText.contains("TARANTINO_CONSUL_"),
                "start-consul.sh must not define non-SPEC TARANTINO_CONSUL_* variables (SPEC §4.7)");

        for (Path script : List.of(entrypointScript, reloadScript, startConsulScript)) {
            CommandOutput syntax = runShell(sh, List.of("-n", toShellPath(script)), Map.of());
            assertEquals(0, syntax.exitCode(), "sh -n failed for " + script.getFileName() + ": " + syntax.stderr());
        }

        Path confDir = tempDir.resolve("conf.d");
        Files.createDirectories(confDir);
        Path callsLog = tempDir.resolve("calls.log");
        Path fakeNginx = writeScript(tempDir.resolve("fake-nginx.sh"),
                "#!/bin/sh\nprintf 'nginx %s\\n' \"$*\" >> '" + toShellPath(callsLog) + "'\n");
        Path failingNginx = writeScript(tempDir.resolve("failing-nginx.sh"),
                "#!/bin/sh\nprintf 'nginx: invalid upstream directive\\n' >&2\nexit 1\n");
        Path fakeCt = writeScript(tempDir.resolve("fake-ct.sh"),
                "#!/bin/sh\nprintf 'ct routing=%s consul=%s args=%s\\n' \"$TARANTINO_ROUTING\" \"$CONSUL_HTTP_ADDR\" \"$*\" >> '"
                        + toShellPath(callsLog) + "'\n");
        Path fakeConsul = writeScript(tempDir.resolve("fake-consul.sh"),
                "#!/bin/sh\nprintf 'consul %s\\n' \"$*\" >> '" + toShellPath(callsLog) + "'\n");

        Map<String, String> baseGatewayEnv = new HashMap<>();
        baseGatewayEnv.put("GATEWAY_CONF_DIR", toShellPath(confDir));
        baseGatewayEnv.put("GATEWAY_NGINX_BIN", toShellPath(fakeNginx));
        baseGatewayEnv.put("GATEWAY_CONSUL_TEMPLATE_BIN", toShellPath(fakeCt));
        baseGatewayEnv.put("GATEWAY_CONSUL_TEMPLATE_CONFIG", toShellPath(RepositoryFiles.require("cluster/gateway/consul-template.hcl")));
        baseGatewayEnv.put("TARANTINO_NODE", "n1");

        Files.writeString(confDir.resolve("upstreams.conf"),
                "upstream query_ready {\n    zone query_ready 64k;\n"
                        + "    server 10.0.0.12:7000 max_fails=1 fail_timeout=10s;\n"
                        + "    server 10.0.0.11:7000 max_fails=1 fail_timeout=10s;\n}\n");
        CommandOutput reloadSorted = runShell(sh, List.of(toShellPath(reloadScript)), baseGatewayEnv);
        assertEquals(0, reloadSorted.exitCode(), reloadSorted.stderr());
        Matcher sortedMatcher = ROUTING_LINE_MS_PATTERN.matcher(reloadSorted.stdout().trim());
        assertTrue(sortedMatcher.matches(), "Unexpected routing line: " + reloadSorted.stdout());
        assertEquals("10.0.0.11:7000,10.0.0.12:7000", sortedMatcher.group(1));

        Files.writeString(confDir.resolve("upstreams.conf"),
                "upstream query_ready {\n    zone query_ready 64k;\n    server 127.0.0.1:1 down;\n}\n");
        CommandOutput reloadEmpty = runShell(sh, List.of(toShellPath(reloadScript)), baseGatewayEnv);
        assertEquals(0, reloadEmpty.exitCode(), reloadEmpty.stderr());
        Matcher emptyMatcher = ROUTING_LINE_MS_PATTERN.matcher(reloadEmpty.stdout().trim());
        assertTrue(emptyMatcher.matches(), "Unexpected empty routing line: " + reloadEmpty.stdout());
        assertEquals("-", emptyMatcher.group(1));

        Map<String, String> failingReloadEnv = new HashMap<>(baseGatewayEnv);
        failingReloadEnv.put("GATEWAY_NGINX_BIN", toShellPath(failingNginx));
        CommandOutput reloadFailure = runShell(sh, List.of(toShellPath(reloadScript)), failingReloadEnv);
        assertNotEquals(0, reloadFailure.exitCode());
        assertTrue(reloadFailure.stderr().contains("invalid upstream directive"),
                "reload.sh must let nginx -t stderr through, got: " + reloadFailure.stderr());

        CommandOutput defaultEntrypoint = runShell(sh, List.of(toShellPath(entrypointScript)), baseGatewayEnv);
        assertEquals(0, defaultEntrypoint.exitCode(), defaultEntrypoint.stderr());
        assertEquals("listen 80;", Files.readString(confDir.resolve("public-listen.conf")).trim());
        String retryOn = Files.readString(confDir.resolve("public-retry.conf"));
        assertTrue(retryOn.contains("proxy_next_upstream error timeout http_503;"));
        assertTrue(retryOn.contains("proxy_next_upstream_tries 2;"));
        assertTrue(retryOn.contains("proxy_next_upstream_timeout 15s;"));

        Map<String, String> toggleEnv = new HashMap<>(baseGatewayEnv);
        toggleEnv.put("TARANTINO_ROUTING", "liveness");
        toggleEnv.put("TARANTINO_GATEWAY_RETRY", "off");
        toggleEnv.put("TARANTINO_PUBLIC_PORT", "8080");
        toggleEnv.put("TARANTINO_CONSUL", "http://consul:8500");
        CommandOutput toggledEntrypoint = runShell(sh, List.of(toShellPath(entrypointScript)), toggleEnv);
        assertEquals(0, toggledEntrypoint.exitCode(), toggledEntrypoint.stderr());
        assertEquals("listen 8080;", Files.readString(confDir.resolve("public-listen.conf")).trim());
        assertEquals("proxy_next_upstream off;", Files.readString(confDir.resolve("public-retry.conf")).trim());
        assertTrue(Files.readString(callsLog).contains("ct routing=liveness consul=http://consul:8500"));

        for (Map.Entry<String, String> invalidCase : Map.of(
                "TARANTINO_ROUTING", "invalid",
                "TARANTINO_GATEWAY_RETRY", "maybe",
                "TARANTINO_PUBLIC_PORT", "70000").entrySet()) {
            Map<String, String> badEnv = new HashMap<>(baseGatewayEnv);
            badEnv.put(invalidCase.getKey(), invalidCase.getValue());
            assertNotEquals(0, runShell(sh, List.of(toShellPath(entrypointScript)), badEnv).exitCode());
        }

        Map<String, String> consulEnv = new HashMap<>();
        consulEnv.put("CONSUL_BIN", toShellPath(fakeConsul));
        consulEnv.put("CONSUL_CONFIG_DIR", toShellPath(RepositoryFiles.require("cluster/consul")));
        consulEnv.put("CONSUL_ROLE", "server");
        consulEnv.put("CONSUL_BOOTSTRAP_EXPECT", "1");
        consulEnv.put("TARANTINO_NODE", "n1");
        consulEnv.put("TARANTINO_ADVERTISE_HOST", "10.0.0.11");
        consulEnv.put("CONSUL_JOIN", "10.0.0.11,10.0.0.12,10.0.0.13");
        CommandOutput consulServer = runShell(sh, List.of(toShellPath(startConsulScript)), consulEnv);
        assertEquals(0, consulServer.exitCode(), consulServer.stderr());
        String recordedCalls = Files.readString(callsLog);
        assertTrue(recordedCalls.contains("-node=n1 -bind=10.0.0.11 -advertise=10.0.0.11 -bootstrap-expect=1 "
                + "-retry-join=10.0.0.11 -retry-join=10.0.0.12 -retry-join=10.0.0.13"), recordedCalls);

        Map<String, String> clientNoJoin = new HashMap<>(consulEnv);
        clientNoJoin.put("CONSUL_ROLE", "client");
        clientNoJoin.remove("CONSUL_JOIN");
        clientNoJoin.remove("CONSUL_BOOTSTRAP_EXPECT");
        assertNotEquals(0, runShell(sh, List.of(toShellPath(startConsulScript)), clientNoJoin).exitCode());

        Map<String, String> clientWithBootstrap = new HashMap<>(consulEnv);
        clientWithBootstrap.put("CONSUL_ROLE", "client");
        assertNotEquals(0, runShell(sh, List.of(toShellPath(startConsulScript)), clientWithBootstrap).exitCode());
    }

    @Test
    void validatesCiWorkflowShellCheckAndDockerSkipGuards() throws IOException {
        String ci = Files.readString(RepositoryFiles.require(".github/workflows/ci.yml"));
        assertTrue(ci.contains(
                "find scripts cluster -name '*.sh' -print0 | xargs -0 docker run --rm -v \"$PWD:/mnt\" -w /mnt koalaman/shellcheck:v0.11.0 --severity=error"));
        assertTrue(ci.contains("TEST-org.ulpgc.tarantino.checks.GatewayConsulDockerTest.xml"));
        assertTrue(ci.contains("Docker daemon is unavailable"));
    }

    @Test
    void rejectsCrlfLineEndingsOnLinuxAndAcceptsLf() throws IOException {
        Path lfScript = tempDir.resolve("lf.sh");
        Path crlfScript = tempDir.resolve("crlf.sh");
        Files.writeString(lfScript, "#!/bin/sh\necho ok\n", StandardCharsets.UTF_8);
        Files.writeString(crlfScript, "#!/bin/sh\r\necho ok\r\n", StandardCharsets.UTF_8);

        assertLfLineEndings(lfScript, "Linux");
        assertThrows(AssertionError.class, () -> assertLfLineEndings(crlfScript, "Linux"));
        assertLfLineEndings(crlfScript, "Windows 11");
    }

    @Test
    void dockerLogMatcherIgnoresStaleStartupLinesBeforeOffset() {
        Pattern emptyRouting = Pattern.compile(
                "^routing upstream=query_ready members=- at=\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z gateway=test-n1$",
                Pattern.MULTILINE);
        String beforeUnready = "routing upstream=query_ready members=- at=2026-12-07T17:00:00.001Z gateway=test-n1\n"
                + "routing upstream=query_ready members=172.18.0.3:7000 at=2026-12-07T17:00:02.100Z gateway=test-n1\n";
        int offset = beforeUnready.length();

        assertFalse(GatewayConsulDockerTest.matchesAfterOffset(beforeUnready, offset, emptyRouting));
        String afterUnready = beforeUnready
                + "routing upstream=query_ready members=- at=2026-12-07T17:00:05.250Z gateway=test-n1\n";
        assertTrue(GatewayConsulDockerTest.matchesAfterOffset(afterUnready, offset, emptyRouting));
    }

    private static void assertBalancedBraces(String text, String name) {
        int depth = 0;
        boolean inSingleQuotes = false;
        for (int index = 0; index < text.length(); index++) {
            char current = text.charAt(index);
            if (current == '\'') {
                inSingleQuotes = !inSingleQuotes;
            } else if (!inSingleQuotes) {
                if (current == '{') {
                    depth++;
                } else if (current == '}') {
                    depth--;
                    assertTrue(depth >= 0, "Unmatched '}' in " + name);
                }
            }
        }
        assertEquals(0, depth, "Unclosed '{' in " + name);
    }

    private static int countMatches(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        int count = 0;
        while (matcher.find()) {
            count++;
        }
        return count;
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        int fromIndex = 0;
        while ((fromIndex = text.indexOf(needle, fromIndex)) >= 0) {
            count++;
            fromIndex += needle.length();
        }
        return count;
    }

    private static Path findPosixShell() {
        List<Path> candidates = List.of(
                Path.of("/bin/sh"),
                Path.of("C:/msys64/usr/bin/sh.exe"),
                Path.of("C:/Program Files/Git/bin/sh.exe"),
                Path.of("C:/Program Files/Git/usr/bin/sh.exe")
        );
        Optional<Path> found = candidates.stream().filter(Files::isRegularFile).findFirst();
        return found.orElseThrow(() -> new IllegalStateException("POSIX sh binary not found"));
    }

    static void assertLfLineEndings(Path script, String osName) throws IOException {
        if (osName.toLowerCase(Locale.ROOT).contains("linux")) {
            String raw = Files.readString(script, StandardCharsets.UTF_8);
            assertFalse(raw.contains("\r"), script.getFileName() + " must use LF line endings on Linux");
        }
    }

    private static Path copyNormalizedScript(Path source, Path target) throws IOException {
        assertLfLineEndings(source, System.getProperty("os.name", ""));
        String normalized = Files.readString(source, StandardCharsets.UTF_8).replace("\r\n", "\n").replace("\r", "\n");
        return writeScript(target, normalized);
    }

    private static Path writeScript(Path target, String content) throws IOException {
        Files.writeString(target, content, StandardCharsets.UTF_8);
        target.toFile().setExecutable(true);
        return target;
    }

    private static String toShellPath(Path path) {
        return path.toAbsolutePath().toString().replace('\\', '/');
    }

    private static CommandOutput runShell(Path sh, List<String> args, Map<String, String> envOverrides)
            throws IOException, InterruptedException {
        List<String> command = new java.util.ArrayList<>();
        command.add(sh.toString());
        command.addAll(args);
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().putAll(envOverrides);
        Process process = builder.start();
        String stdout = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        String stderr = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
        int exitCode = process.waitFor();
        return new CommandOutput(exitCode, stdout, stderr);
    }

    private record CommandOutput(int exitCode, String stdout, String stderr) {
    }
}
