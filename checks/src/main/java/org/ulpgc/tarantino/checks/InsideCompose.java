package org.ulpgc.tarantino.checks;

import org.ulpgc.tarantino.common.config.NodeRequests;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import static java.net.HttpURLConnection.HTTP_OK;

/**
 * Executes HTTP checks inside a service container on a remote cluster node ({@code docker compose exec -T ... curl}): through
 * the node's desktop service when it runs {@code checks}, else over SSH, without requiring Docker on the operator host
 * (SPEC §2.4, §6.1 and §14.7).
 */
final class InsideCompose {

    private static final String GET = "GET";
    private static final String BLANK_LINE = "\r?\n\r?\n";
    private static final String LINE_BREAK = "\r?\n";
    private static final String SPACES = "\\s+";
    private static final int STATUS_TOKEN = 1;
    private static final char HEADER_SEPARATOR = ':';
    private static final String SAFE_SERVICE_NAME = "^[A-Za-z0-9._-]+$";

    private final CheckedClient client;
    private final SshRemoteClient ssh;
    private final Optional<String> remoteComposeFile;
    private final Duration curlTimeout;

    InsideCompose(CheckedClient client, SshRemoteClient ssh) {
        this(client, ssh, Optional.empty(), client.requestTimeout());
    }

    InsideCompose(CheckedClient client, SshRemoteClient ssh, Optional<String> remoteComposeFile, Duration curlTimeout) {
        this.client = client;
        this.ssh = ssh;
        this.remoteComposeFile = remoteComposeFile == null ? Optional.empty() : remoteComposeFile.filter(path -> !path.isBlank());
        this.curlTimeout = curlTimeout;
    }

    /** Sends {@code GET url} from inside {@code service} on {@code node}, validating the response against OpenAPI. */
    CheckedClient.Response get(NodeInventory.Node node, String service, String url, String apiPath)
            throws IOException, InterruptedException {
        ParsedHttp parsed = executeCurl(node, service, url);
        return client.validateAndWrap(GET, apiPath, parsed.status(), parsed.headers(), parsed.body());
    }

    /** Sends {@code GET url} from inside {@code service} on {@code node} without OpenAPI validation. */
    CheckedClient.Response getRaw(NodeInventory.Node node, String service, String url)
            throws IOException, InterruptedException {
        ParsedHttp parsed = executeCurl(node, service, url);
        return client.wrapRaw(parsed.status(), parsed.headers(), parsed.body());
    }

    List<String> remoteComposeArgs(String service, String url) {
        validateServiceName(service);
        validateHttpUrl(url);
        long timeoutSeconds = Math.max(1L, curlTimeout.toSeconds());
        List<String> args = new ArrayList<>(List.of("docker", "compose"));
        remoteComposeFile.ifPresent(file -> args.addAll(List.of("-f", file)));
        args.addAll(List.of("exec", "-T", service, "curl", "-isS", "--max-time", String.valueOf(timeoutSeconds), url));
        return List.copyOf(args);
    }

    private ParsedHttp executeCurl(NodeInventory.Node node, String service, String url)
            throws IOException, InterruptedException {
        Optional<NodeRequests> desktop = NodeRequests.bound();
        if (desktop.isPresent()) {
            validateServiceName(service);
            validateHttpUrl(url);
            return parse(desktop.get().getInside(node.name(), service, url));
        }
        RemoteExecutor.CommandResult result = ssh.run(node, remoteComposeArgs(service, url));
        if (result.exitCode() != 0) {
            String details = !result.stderr().isBlank() ? result.stderr().strip() : result.stdout().strip();
            throw new IOException("Remote docker compose exec failed on node " + node.name()
                    + " for service " + service + " (exit code " + result.exitCode() + "): " + details);
        }
        return parse(result.stdout());
    }

    static ParsedHttp parse(String output) throws IOException {
        if (output == null || output.isBlank()) {
            throw new IOException("Empty HTTP response received from remote curl");
        }
        String remaining = output;
        while (remaining.startsWith("HTTP/1.1 100") || remaining.startsWith("HTTP/1.0 100")) {
            String[] split = remaining.split(BLANK_LINE, 2);
            if (split.length < 2) {
                break;
            }
            remaining = split[1];
        }
        String[] headersAndBody = remaining.split(BLANK_LINE, 2);
        List<String> lines = List.of(headersAndBody[0].split(LINE_BREAK));
        if (lines.isEmpty() || !lines.getFirst().trim().startsWith("HTTP/")) {
            throw new IOException("Malformed HTTP status line from remote curl: " + lines.stream().findFirst().orElse(""));
        }
        String body = headersAndBody.length > 1 ? headersAndBody[1].trim() : "";
        return new ParsedHttp(status(lines.getFirst()), headers(lines.subList(1, lines.size())), body);
    }

    private static int status(String statusLine) throws IOException {
        String[] tokens = statusLine.trim().split(SPACES);
        if (tokens.length <= STATUS_TOKEN) {
            return HTTP_OK;
        }
        try {
            return Integer.parseInt(tokens[STATUS_TOKEN]);
        } catch (NumberFormatException exception) {
            throw new IOException("Invalid HTTP status code in status line: " + statusLine, exception);
        }
    }

    private static Map<String, List<String>> headers(List<String> lines) {
        return lines.stream()
                .map(String::trim)
                .filter(line -> line.indexOf(HEADER_SEPARATOR) > 0)
                .collect(Collectors.groupingBy(
                        line -> line.substring(0, line.indexOf(HEADER_SEPARATOR)).trim(),
                        LinkedHashMap::new,
                        Collectors.mapping(line -> line.substring(line.indexOf(HEADER_SEPARATOR) + 1).trim(), Collectors.toList())));
    }

    private static void validateServiceName(String service) {
        if (service == null || service.isBlank() || service.startsWith("-") || !service.matches(SAFE_SERVICE_NAME)) {
            throw new IllegalArgumentException("Invalid service name: " + service);
        }
    }

    private static void validateHttpUrl(String url) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("URL must not be blank");
        }
        URI uri = URI.create(url);
        String scheme = uri.getScheme();
        if (scheme == null || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))) {
            throw new IllegalArgumentException("URL must use http or https: " + url);
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw new IllegalArgumentException("URL must include a host: " + url);
        }
    }

    record ParsedHttp(int status, Map<String, List<String>> headers, String body) {
    }
}
