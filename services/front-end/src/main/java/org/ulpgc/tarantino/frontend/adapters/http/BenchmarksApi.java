package org.ulpgc.tarantino.frontend.adapters.http;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.javalin.Javalin;
import io.javalin.http.Context;
import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.devops.deployment.commands.Enrollment;
import org.ulpgc.tarantino.devops.deployment.commands.GroupDirectory;
import org.ulpgc.tarantino.devops.deployment.model.group.Announcement;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.model.group.RegistryAddress;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;
import org.ulpgc.tarantino.devops.integrationtest.model.benchmark.BenchmarkPack;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The Benchmark page's routes of the admin API (SPEC §14.5): each group discovery sees, with its operator machine and
 * its latest benchmark job, and what the page sends to or reads from that operator machine's peer API.
 */
public final class BenchmarksApi {

    private static final String GROUP_ID = "group_id";
    private static final String SIX = "six";
    private static final int SIX_NODES = 6;
    private static final Duration CONNECT = Duration.ofSeconds(2);
    private static final Duration ANSWER = Duration.ofMinutes(2);

    private final Enrollment enrollment;
    private final GroupDirectory directory;
    private final int peerPort;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(CONNECT).build();

    public BenchmarksApi(Enrollment enrollment, GroupDirectory directory, int peerPort) {
        this.enrollment = enrollment;
        this.directory = directory;
        this.peerPort = peerPort;
    }

    public void register(Javalin app) {
        app.get("/api/benchmarks", context -> context.json(Map.of("groups", groups().stream().map(this::view).toList())));
        app.post("/api/benchmarks/{group_id}", this::start);
        app.get("/api/benchmarks/{group_id}/jobs/{job_id}/log", context -> forward(context, "/peer/jobs/" + context.pathParam("job_id") + "/log?from="
                + context.queryParamAsClass("from", Long.class).getOrDefault(0L)));
        app.get("/api/benchmarks/{group_id}/runs/{run_id}/files", context -> forward(context, "/peer/runs/" + context.pathParam("run_id") + "/files"));
        app.get("/api/benchmarks/{group_id}/runs/{run_id}/files/<path>", context -> forward(context,
                "/peer/runs/" + context.pathParam("run_id") + "/files/" + context.pathParam("path")));
    }

    private List<Announcement> groups() {
        Map<String, Announcement> seen = new LinkedHashMap<>();
        enrollment.membership().ifPresent(membership -> seen.put(membership.groupId(), Announcement.of(membership.registry(), membership.copy())));
        directory.visible().forEach(announcement -> seen.putIfAbsent(announcement.groupId(), announcement));
        return new ArrayList<>(seen.values());
    }

    private Map<String, Object> view(Announcement group) {
        Optional<String> operator = operator(group);
        Optional<JsonNode> job = operator.flatMap(base -> get(base + PeerBenchmarksApi.BENCHMARKS)).filter(jobs -> !jobs.isEmpty()).map(jobs -> jobs.get(0));
        Map<String, Object> view = new LinkedHashMap<>();
        view.put(GROUP_ID, group.groupId());
        view.put("name", group.name());
        view.put("operator", operator.map(base -> URI.create(base).getHost()).orElse(null));
        view.put("packs", Arrays.stream(BenchmarkPack.values()).map(BenchmarkPack::id)
                .filter(pack -> !pack.equals(SIX) || nodes(group) >= SIX_NODES).toList());
        view.put("job", job.orElse(null));
        view.put("run_ids", job.map(found -> found.path("run_ids")).orElse(TarantinoJson.mapper().createArrayNode()));
        return view;
    }

    private static long nodes(Announcement group) {
        return group.members().stream().filter(member -> member.seat() != null && member.seat().node()).count();
    }

    private Optional<String> operator(Announcement group) {
        int port = RegistryAddress.parse(group.registry(), peerPort).registry().port();
        return group.members().stream().filter(member -> member.seat() == Seat.OPERATOR).findFirst()
                .map(member -> "http://" + member.address() + ":" + member.peerPortOr(port));
    }

    private Announcement group(Context context) {
        String groupId = context.pathParam(GROUP_ID);
        return groups().stream().filter(found -> found.groupId().equals(groupId)).findFirst()
                .orElseThrow(() -> new ProblemException(ProblemCode.INVALID_PARAMETER, GROUP_ID, "No group " + groupId + " on the LAN"));
    }

    private void start(Context context) {
        Announcement group = group(context);
        ObjectNode body = TarantinoJson.read(context.body().isBlank() ? "{}" : context.body(), ObjectNode.class);
        body.put(GROUP_ID, group.groupId());
        String base = operator(group).orElseThrow(() -> unavailable(group));
        send(context, group, HttpRequest.newBuilder(URI.create(base + PeerBenchmarksApi.BENCHMARKS)).timeout(ANSWER)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body.toString())).build());
    }

    private void forward(Context context, String path) {
        Announcement group = group(context);
        String base = operator(group).orElseThrow(() -> unavailable(group));
        send(context, group, HttpRequest.newBuilder(URI.create(base + path)).timeout(ANSWER).GET().build());
    }

    private void send(Context context, Announcement group, HttpRequest request) {
        try {
            HttpResponse<byte[]> answer = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
            context.status(answer.statusCode()).contentType(answer.headers().firstValue("Content-Type").orElse("application/octet-stream")).result(answer.body());
        } catch (IOException silent) {
            throw unavailable(group);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw unavailable(group);
        }
    }

    private Optional<JsonNode> get(String url) {
        try {
            HttpResponse<String> answer = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(CONNECT).GET().build(), HttpResponse.BodyHandlers.ofString());
            return answer.statusCode() == 200 ? Optional.of(TarantinoJson.read(answer.body(), JsonNode.class)) : Optional.empty();
        } catch (IOException silent) {
            return Optional.empty();
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private static ProblemException unavailable(Announcement group) {
        return new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE, "Group " + group.name() + " has no operator machine that answers");
    }
}
