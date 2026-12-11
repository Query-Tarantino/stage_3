package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.ulpgc.tarantino.devops.core.adapters.EnvFiles;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.commands.DeployGroup;
import org.ulpgc.tarantino.devops.deployment.commands.Enrollment;
import org.ulpgc.tarantino.devops.deployment.commands.PlanDeployment;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.ports.DeploymentRecord;
import org.ulpgc.tarantino.devops.deployment.ports.NodeFleet;
import org.ulpgc.tarantino.devops.integrationtest.ports.GroupDeployment;
import org.ulpgc.tarantino.devops.integrationtest.ports.NodeJob;
import org.ulpgc.tarantino.devops.integrationtest.ports.Recording;
import org.ulpgc.tarantino.devops.monitor.commands.CollectLogs;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** The group of this operator machine, through {@code deployment.deploy}, {@code deployment.teardown} and {@code monitor.collect} (SPEC §14.7). */
public final class EnrolledGroupDeployment implements GroupDeployment {

    private static final String DEFAULT_PUBLIC_PORT = "80";
    private static final int OPERATIONS_PORT = 8081;
    private static final int CONSUL_HTTP_PORT = 8500;
    private static final int LOAD_GATEWAYS = 2;
    private static final String WORKLOAD = "workload";

    private final Enrollment enrollment;
    private final DeployGroup deploy;
    private final DeploymentRecord record;
    private final CollectLogs logs;
    private final NodeFleet fleet;
    private final Clock clock;
    private final Path cluster;
    private final Map<String, String> processEnvironment;

    public EnrolledGroupDeployment(Enrollment enrollment, DeployGroup deploy, DeploymentRecord record, CollectLogs logs, NodeFleet fleet,
                                   Clock clock, Path cluster, Map<String, String> processEnvironment) {
        this.enrollment = enrollment;
        this.deploy = deploy;
        this.record = record;
        this.logs = logs;
        this.fleet = fleet;
        this.clock = clock;
        this.cluster = cluster;
        this.processEnvironment = Map.copyOf(processEnvironment);
    }

    @Override
    public int deploy(DeploymentChoice choice, OperationOutput output) throws InterruptedException {
        return deploy.deploy(choice, output);
    }

    @Override
    public int teardown(OperationOutput output) throws InterruptedException {
        return deploy.teardown(output);
    }

    /**
     * As {@code export_lab_defaults} and {@code export_cluster_environment}: what the process has wins, then the
     * deployment's files and variants, then the addresses and the distribution's workload.
     */
    @Override
    public Map<String, String> environment(DeploymentChoice choice) {
        Map<String, String> environment = new HashMap<>(processEnvironment);
        EnvFiles.read(cluster.resolve("designs").resolve(choice.design() + ".env")).forEach(environment::putIfAbsent);
        choice.variants().forEach(environment::putIfAbsent);
        EnvFiles.read(cluster.resolve("timing.env")).forEach(environment::putIfAbsent);
        List<String> servers = group().nodes().stream().limit(PlanDeployment.SERVER_COUNT).map(Member::address).toList();
        String first = servers.getFirst();
        environment.putIfAbsent("TARANTINO_PUBLIC_URL", publicUrl(first));
        environment.putIfAbsent("TARANTINO_OPERATIONAL_URL", "http://" + first + ":" + OPERATIONS_PORT);
        environment.putIfAbsent("TARANTINO_CONSUL", "http://" + first + ":" + CONSUL_HTTP_PORT);
        environment.putIfAbsent("TARANTINO_MONGO_URI", PlanDeployment.mongoUri(servers));
        environment.putIfAbsent("TARANTINO_WORKLOAD", cluster.resolveSibling(WORKLOAD).toString());
        return environment;
    }

    @Override
    public List<String> loadGateways() {
        return group().nodes().stream().limit(LOAD_GATEWAYS).map(Member::address).map(this::publicUrl).toList();
    }

    @Override
    public Optional<String> nodeAddress(String seat) {
        return group().nodes().stream().filter(node -> node.seat().id().equals(seat)).map(Member::address).findFirst();
    }

    private String publicUrl(String address) {
        return "http://" + address + ":" + EnvFiles.read(cluster.resolve("resources.env")).getOrDefault("TARANTINO_PUBLIC_PORT", DEFAULT_PUBLIC_PORT);
    }

    @Override
    public Map<String, String> environment() {
        return environment(record.last().orElseGet(() -> new DeploymentChoice(group().design(), DeploymentChoice.FIRST_CONFIGURATION)));
    }

    @Override
    public int collect(Path runDirectory, Optional<String> trial, OperationOutput output) throws InterruptedException {
        return logs.collect(group(), runDirectory, trial, output);
    }

    @Override
    public int onNodes(List<String> seats, String operation, List<String> arguments, OperationOutput output) throws InterruptedException {
        return FleetActions.together(fleet, group(), seats, OperationName.parse(operation), arguments, output::line);
    }

    @Override
    public NodeJob startOnNode(String seat, String operation, List<String> arguments, OperationOutput output) {
        Group group = group();
        Member node = group.nodes().stream().filter(member -> member.seat().id().equals(seat)).findFirst()
                .orElseThrow(() -> new IllegalStateException(seat + " is not a node seat of the group"));
        String jobId = fleet.start(node, group.groupId(), OperationName.parse(operation), arguments);
        CompletableFuture<Integer> exit = new CompletableFuture<>();
        Thread.ofVirtual().start(() -> {
            try {
                exit.complete(fleet.await(node, jobId, output::line));
            } catch (InterruptedException | RuntimeException failed) {
                exit.completeExceptionally(failed);
            }
        });
        return new NodeJob() {
            @Override
            public boolean awaitEnd(Duration timeout) throws InterruptedException {
                try {
                    exit.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
                    return true;
                } catch (ExecutionException failed) {
                    return true;
                } catch (TimeoutException running) {
                    return false;
                }
            }

            @Override
            public void stop() {
                fleet.stop(node, jobId);
            }
        };
    }

    @Override
    public Recording record(Path runDirectory) {
        return FleetRecording.start(fleet, group(), runDirectory, clock);
    }

    private Group group() {
        return enrollment.refresh().orElseThrow(() -> new IllegalStateException("This computer has no group"));
    }
}
