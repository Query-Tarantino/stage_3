package org.ulpgc.tarantino.devops.deployment.commands;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;
import org.ulpgc.tarantino.devops.deployment.model.deploy.NodeAddress;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;
import org.ulpgc.tarantino.devops.deployment.model.roles.ClusterWorker;
import org.ulpgc.tarantino.devops.deployment.ports.DeploymentRecord;
import org.ulpgc.tarantino.devops.deployment.ports.DeploymentSource;
import org.ulpgc.tarantino.devops.deployment.ports.NodeFleet;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;
import java.util.stream.IntStream;

/**
 * {@code deployment.deploy} and {@code deployment.teardown} from the operator machine: what {@code cluster/deploy.sh}
 * and {@code cluster/teardown.sh} did over SSH, done through each node's desktop service (SPEC §14.7).
 */
public final class DeployGroup {

    public static final OperationName NODE_TEARDOWN = OperationName.parse("deployment.node-teardown");
    public static final OperationName SEAT_UP = OperationName.parse("deployment.seat-up");
    private static final int FAILED = 1;

    private final Enrollment enrollment;
    private final NodeFleet fleet;
    private final DeploymentSource source;
    private final DeploymentRecord record;
    private final Supplier<List<ClusterWorker>> workers;
    private final Duration wait;
    private final Duration poll;

    public DeployGroup(Enrollment enrollment, NodeFleet fleet, DeploymentSource source, DeploymentRecord record,
                       Supplier<List<ClusterWorker>> workers, Duration wait, Duration poll) {
        this.enrollment = enrollment;
        this.fleet = fleet;
        this.source = source;
        this.record = record;
        this.workers = workers;
        this.wait = wait;
        this.poll = poll;
    }

    public int deploy(DeploymentChoice choice, OperationOutput output) throws InterruptedException {
        Group group = operatorsGroup();
        List<Member> nodes = group.nodes();
        Map<String, String> configuration = source.inputs(choice, addresses(nodes)).configurationValues();
        List<String> expected = expectedWorkers(nodes, configuration);
        enrollment.design(choice.design());
        output.line("Group " + group.name() + " runs " + choice.design() + " " + choice.configuration() + " on " + nodes.stream().map(node -> node.seat().id()).toList());
        if (!onEveryNode(group, nodes, NODE_TEARDOWN, List.of(), output)) {
            return FAILED;
        }
        record.keep(choice);
        if (!onEveryNode(group, nodes, SEAT_UP, choice.arguments(), output)) {
            return FAILED;
        }
        if (!everyWorkerAlive(expected)) {
            output.line("Every worker of " + choice.configuration() + " alive in GET /control/workers did not happen within " + wait.toSeconds() + " s");
            return FAILED;
        }
        output.line(choice.design() + " " + choice.configuration() + " is deployed: " + String.join(" ", expected));
        return 0;
    }

    public int teardown(OperationOutput output) throws InterruptedException {
        Group group = operatorsGroup();
        return onEveryNode(group, group.nodes(), NODE_TEARDOWN, List.of(), output) ? 0 : FAILED;
    }

    private Group operatorsGroup() {
        Group group = enrollment.refresh().orElseThrow(() -> new IllegalStateException("This computer has no group"));
        if (!group.holder(Seat.OPERATOR).map(Member::machineId).filter(enrollment.machine().machineId()::equals).isPresent()) {
            throw new IllegalStateException("Only the operator machine of group " + group.name() + " deploys it");
        }
        if (group.nodes().size() < PlanDeployment.SERVER_COUNT) {
            throw new IllegalStateException("Group " + group.name() + " needs n1, n2 and n3 to deploy");
        }
        return group;
    }

    private boolean onEveryNode(Group group, List<Member> nodes, OperationName operation, List<String> arguments, OperationOutput output)
            throws InterruptedException {
        try (ExecutorService perNode = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Integer>> exits = nodes.stream().map(node -> perNode.submit(() -> onNode(group, node, operation, arguments, output))).toList();
            boolean succeeded = true;
            for (int index = 0; index < nodes.size(); index++) {
                int exit = exitOf(exits.get(index), nodes.get(index), output);
                if (exit != 0) {
                    output.line(operation + " on " + nodes.get(index).seat().id() + " exited with " + exit);
                    succeeded = false;
                }
            }
            return succeeded;
        }
    }

    private int onNode(Group group, Member node, OperationName operation, List<String> arguments, OperationOutput output) throws InterruptedException {
        String prefix = "[" + node.seat().id() + "] ";
        String jobId = fleet.start(node, group.groupId(), operation, arguments);
        return fleet.await(node, jobId, line -> said(output, prefix + line));
    }

    private static int exitOf(Future<Integer> exit, Member node, OperationOutput output) throws InterruptedException {
        try {
            return exit.get();
        } catch (ExecutionException failed) {
            said(output, "[" + node.seat().id() + "] " + failed.getCause().getMessage());
            return FAILED;
        }
    }

    private static void said(OperationOutput output, String line) {
        synchronized (output) {
            output.line(line);
        }
    }

    private boolean everyWorkerAlive(List<String> expected) throws InterruptedException {
        long deadline = System.nanoTime() + wait.toNanos();
        while (!aliveWorkers().equals(expected)) {
            if (System.nanoTime() >= deadline) {
                return false;
            }
            Thread.sleep(poll);
        }
        return true;
    }

    private List<String> aliveWorkers() {
        try {
            return workers.get().stream().filter(ClusterWorker::alive).map(ClusterWorker::workerId).sorted().toList();
        } catch (RuntimeException unanswered) {
            return List.of();
        }
    }

    private static List<String> expectedWorkers(List<Member> nodes, Map<String, String> configuration) {
        int workerNodes = Integer.parseInt(configuration.get(PlanDeployment.WORKER_NODES));
        int perNode = Integer.parseInt(configuration.get(PlanDeployment.WORKERS_PER_NODE));
        if (nodes.size() < workerNodes) {
            throw new IllegalStateException("The configuration needs " + workerNodes + " worker nodes; the group has " + nodes.size());
        }
        return nodes.subList(0, workerNodes).stream()
                .flatMap(node -> IntStream.rangeClosed(1, perNode).mapToObj(number -> node.seat().id() + "-w" + number)).sorted().toList();
    }

    private static List<NodeAddress> addresses(List<Member> nodes) {
        return nodes.stream().map(node -> new NodeAddress(node.seat().id(), node.address())).toList();
    }
}
