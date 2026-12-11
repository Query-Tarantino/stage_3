package org.ulpgc.tarantino.devops.deployment.adapters.peer;

import com.fasterxml.jackson.databind.JsonNode;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.ports.NodeFleet;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * {@code POST /peer/operations/{operation}}, {@code GET /peer/jobs/{job_id}} with its log, polled and given line by
 * line, and {@code DELETE /peer/jobs/{job_id}} (SPEC §14.4).
 */
public final class HttpNodeFleet implements NodeFleet {

    private static final int ACCEPTED = 202;
    private static final int OK = 200;
    private static final int NOT_FOUND = 404;
    private static final String RUNNING = "RUNNING";
    private static final char NEW_LINE = '\n';
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final int peerPort;
    private final Duration poll;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();

    public HttpNodeFleet(int peerPort, Duration poll) {
        this.peerPort = peerPort;
        this.poll = poll;
    }

    @Override
    public String start(Member node, String groupId, OperationName operation, List<String> arguments) {
        String body = TarantinoJson.write(Map.of("group_id", groupId, "arguments", arguments));
        HttpResponse<String> answer = send(node, "/peer/operations/" + operation, HttpRequest.newBuilder()
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)));
        if (answer.statusCode() != ACCEPTED) {
            throw new IllegalStateException(node.seat().id() + " refused " + operation + ": " + answer.statusCode() + " " + answer.body());
        }
        return TarantinoJson.read(answer.body(), JsonNode.class).path("job_id").asText();
    }

    @Override
    public int await(Member node, String jobId, Consumer<String> lines) throws InterruptedException {
        long read = 0;
        while (true) {
            JsonNode job = TarantinoJson.read(ok(node, "/peer/jobs/" + jobId), JsonNode.class);
            boolean ended = !RUNNING.equals(job.path("status").asText());
            String log = ok(node, "/peer/jobs/" + jobId + "/log?from=" + read);
            String whole = ended ? log : log.substring(0, log.lastIndexOf(NEW_LINE) + 1);
            read += whole.getBytes(StandardCharsets.UTF_8).length;
            whole.lines().forEach(lines);
            if (ended) {
                return job.path("exit_code").asInt();
            }
            Thread.sleep(poll);
        }
    }

    @Override
    public void stop(Member node, String jobId) {
        HttpResponse<String> answer = send(node, "/peer/jobs/" + jobId, HttpRequest.newBuilder().DELETE());
        if (answer.statusCode() != ACCEPTED && answer.statusCode() != NOT_FOUND) {
            throw new IllegalStateException(node.seat().id() + " answered " + answer.statusCode() + " to stopping " + jobId + ": " + answer.body());
        }
    }

    private String ok(Member node, String path) {
        HttpResponse<String> answer = send(node, path, HttpRequest.newBuilder().GET());
        if (answer.statusCode() != OK) {
            throw new IllegalStateException(node.seat().id() + " answered " + answer.statusCode() + " to " + path + ": " + answer.body());
        }
        return answer.body();
    }

    private HttpResponse<String> send(Member node, String path, HttpRequest.Builder request) {
        try {
            return client.send(request.uri(URI.create("http://" + node.address() + ":" + node.peerPortOr(peerPort) + path)).timeout(TIMEOUT).build(),
                    HttpResponse.BodyHandlers.ofString());
        } catch (IOException unanswered) {
            throw new UncheckedIOException(node.seat().id() + " at " + node.address() + " did not answer", unanswered);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }
}
