package org.ulpgc.tarantino.frontend.adapters.http;

import io.javalin.Javalin;
import io.javalin.http.Context;
import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.devops.core.commands.JobRunner;
import org.ulpgc.tarantino.devops.core.commands.OperationCatalog;
import org.ulpgc.tarantino.devops.core.model.Job;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.JobStore;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.commands.Enrollment;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;
import org.ulpgc.tarantino.devops.integrationtest.model.benchmark.BenchmarkPack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The routes of an operator machine's benchmarks, which any computer of the lab may call (SPEC §14.4, §14.5):
 * {@code POST} and {@code GET /peer/benchmarks}, and the files of its runs through {@link RunFiles}.
 */
public final class PeerBenchmarksApi {

    public static final String BENCHMARKS = "/peer/benchmarks";
    public static final Set<String> OPERATIONS = Arrays.stream(BenchmarkPack.values()).map(BenchmarkPack::operation).collect(Collectors.toUnmodifiableSet());

    private final Enrollment enrollment;
    private final OperationCatalog catalog;
    private final JobStore store;
    private final JobRoutes routes;
    private final RunFiles files;

    public PeerBenchmarksApi(Enrollment enrollment, OperationCatalog catalog, JobRunner jobs, JobStore store, RunFiles files) {
        this.enrollment = enrollment;
        this.catalog = catalog;
        this.store = store;
        this.routes = new JobRoutes(jobs, store);
        this.files = files;
    }

    public void register(Javalin app) {
        app.post(BENCHMARKS, this::start);
        app.get(BENCHMARKS, context -> context.json(benchmarkJobs()));
        files.register(app, "/peer");
    }

    /** Whether a job is a benchmark, which any computer of the lab may read. */
    public static boolean benchmark(Job job) {
        return OPERATIONS.contains(job.operation());
    }

    private void start(Context context) throws Exception {
        BenchmarkRequest request = context.bodyAsClass(BenchmarkRequest.class);
        Group group = operatorsGroup(request.groupId());
        BenchmarkPack pack = BenchmarkPack.named(Optional.ofNullable(request.pack()).orElse(""))
                .orElseThrow(() -> new ProblemException(ProblemCode.INVALID_PARAMETER, "pack", "No pack " + request.pack() + " in SPEC §14.5"));
        List<String> chosen = Optional.ofNullable(request.arguments()).orElse(List.of());
        List<String> arguments;
        try {
            arguments = pack.arguments(chosen, request.dryRun());
        } catch (IllegalArgumentException refused) {
            throw new ProblemException(ProblemCode.INVALID_PARAMETER, "arguments", refused.getMessage());
        }
        if (!request.dryRun()) {
            routes.start(context, OperationName.parse(pack.operation()), arguments, group.name());
            return;
        }
        context.json(new BenchmarkPlan(group.groupId(), enrollment.machine().address(), pack.id(), pack.designs(chosen),
                group.nodes().stream().map(node -> node.seat().id()).toList(), steps(pack, arguments)));
    }

    private List<String> steps(BenchmarkPack pack, List<String> arguments) throws Exception {
        Operation operation = catalog.find(OperationName.parse(pack.operation())).orElseThrow();
        if (!pack.plansItself()) {
            return List.of(operation.usage());
        }
        List<String> printed = new ArrayList<>();
        operation.run(arguments, new OperationOutput() {
            @Override
            public void line(String text) {
                printed.add(text);
            }

            @Override
            public void run(String runId) {
            }
        });
        return printed;
    }

    private List<Job> benchmarkJobs() {
        return store.all().stream().filter(PeerBenchmarksApi::benchmark).sorted(Comparator.comparing(Job::startedAt).reversed()).toList();
    }

    private Group operatorsGroup(String groupId) {
        Group group = enrollment.membership().map(membership -> membership.copy()).filter(found -> found.groupId().equals(groupId))
                .orElseThrow(() -> new ProblemException(ProblemCode.INVALID_PARAMETER, "group_id", "This computer is not in group " + groupId));
        boolean operator = group.holder(Seat.OPERATOR).map(Member::machineId).filter(enrollment.machine().machineId()::equals).isPresent();
        if (!operator) {
            throw new ProblemException(ProblemCode.INVALID_PARAMETER, "group_id", "This computer is not the operator machine of group " + group.name());
        }
        return group;
    }

    record BenchmarkRequest(String groupId, String pack, List<String> arguments, boolean dryRun) {
    }

    record BenchmarkPlan(String groupId, String operator, String pack, List<String> designs, List<String> nodes, List<String> steps) {
    }
}
