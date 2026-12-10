package org.ulpgc.tarantino.frontend.adapters.jobs;

import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.devops.core.model.Job;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.frontend.ports.JobService;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

/** Jobs of the desktop service already running on this computer, through its admin API (SPEC §14.2). */
public final class AdminJobService implements JobService {

    private static final int ACCEPTED = 202;
    private static final int OK = 200;

    private final URI page;
    private final HttpClient client = HttpClient.newHttpClient();

    public AdminJobService(URI page) {
        this.page = page;
    }

    @Override
    public Job start(OperationName operation, List<String> arguments) {
        HttpRequest request = HttpRequest.newBuilder(page.resolve("/api/operations/" + operation)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(TarantinoJson.write(Map.of("arguments", arguments)))).build();
        return TarantinoJson.read(answer(request, ACCEPTED), Job.class);
    }

    @Override
    public Job job(String jobId) {
        return TarantinoJson.read(answer(HttpRequest.newBuilder(page.resolve("/api/jobs/" + jobId)).GET().build(), OK), Job.class);
    }

    @Override
    public String log(String jobId, long from) {
        return answer(HttpRequest.newBuilder(page.resolve("/api/jobs/" + jobId + "/log?from=" + from)).GET().build(), OK);
    }

    private String answer(HttpRequest request, int expected) {
        try {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != expected) {
                throw new IllegalStateException("The desktop service answered " + response.statusCode() + ": " + response.body());
            }
            return response.body();
        } catch (IOException unanswered) {
            throw new UncheckedIOException(unanswered);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }
}
