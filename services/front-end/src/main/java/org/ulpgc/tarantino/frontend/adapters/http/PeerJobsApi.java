package org.ulpgc.tarantino.frontend.adapters.http;

import io.javalin.Javalin;
import io.javalin.http.Context;
import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.devops.core.commands.JobRunner;
import org.ulpgc.tarantino.devops.core.model.Job;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.JobStore;
import org.ulpgc.tarantino.devops.deployment.adapters.peer.PeerMessages;
import org.ulpgc.tarantino.devops.deployment.commands.Enrollment;
import org.ulpgc.tarantino.devops.deployment.model.group.Membership;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * {@code POST /peer/operations/{operation}} from the group's operator machine, and the jobs it started with their logs,
 * which it can stop, and the benchmark jobs, which any computer of the lab may read (SPEC §14.4, §14.5 and §14.7).
 */
public final class PeerJobsApi {

    private final Enrollment enrollment;
    private final Set<OperationName> nodeOperations;
    private final JobRoutes routes;

    public PeerJobsApi(Enrollment enrollment, Set<OperationName> nodeOperations, JobRunner jobs, JobStore store) {
        this.enrollment = enrollment;
        this.nodeOperations = Set.copyOf(nodeOperations);
        this.routes = new JobRoutes(jobs, store);
    }

    public void register(Javalin app) {
        app.post(PeerMessages.OPERATIONS, this::start);
        app.get(PeerMessages.JOB, context -> routes.job(context, readableBy(context)));
        app.get(PeerMessages.JOB_LOG, context -> routes.log(context, readableBy(context)));
        app.delete(PeerMessages.JOB, context -> routes.stop(context, startedForTheOperator(context)));
    }

    private void start(Context context) {
        OperationName name = JobRoutes.operation(context);
        if (!nodeOperations.contains(name)) {
            throw new ProblemException(ProblemCode.INVALID_PARAMETER, "operation", name + " is not a node operation of SPEC §14.7");
        }
        OperationRequest request = context.bodyAsClass(OperationRequest.class);
        Membership membership = operatorsGroup(request.groupId(), context.ip());
        routes.start(context, name, Optional.ofNullable(request.arguments()).orElse(List.of()), membership.copy().name());
    }

    /** A benchmark job for any computer of the lab; a node operation's job only for the group's operator machine. */
    private Predicate<Job> readableBy(Context context) {
        boolean operator = enrollment.membership().map(membership -> enrollment.fromOperator(membership.copy().groupId(), context.ip())).orElse(false);
        return job -> PeerBenchmarksApi.benchmark(job) || operator && nodeOperations.contains(OperationName.parse(job.operation()));
    }

    private Predicate<Job> startedForTheOperator(Context context) {
        String groupId = enrollment.membership().map(membership -> membership.copy().groupId()).orElse("");
        operatorsGroup(groupId, context.ip());
        return job -> nodeOperations.contains(OperationName.parse(job.operation()));
    }

    private Membership operatorsGroup(String groupId, String address) {
        Membership membership = enrollment.membership().filter(found -> found.copy().groupId().equals(groupId))
                .orElseThrow(() -> new ProblemException(ProblemCode.INVALID_PARAMETER, "group_id", "This computer is not in group " + groupId));
        if (!enrollment.fromOperator(groupId, address)) {
            throw new ProblemException(ProblemCode.NOT_A_MEMBER, address + " is not the operator machine of group " + membership.copy().name());
        }
        return membership;
    }

    record OperationRequest(String groupId, List<String> arguments) {
    }
}
