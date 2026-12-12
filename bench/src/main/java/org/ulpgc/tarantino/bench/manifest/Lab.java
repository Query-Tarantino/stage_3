package org.ulpgc.tarantino.bench.manifest;

import org.ulpgc.tarantino.common.config.ToolEnvironment;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.network.LabNodes;
import org.ulpgc.tarantino.bench.network.SessionInventory;
import org.ulpgc.tarantino.bench.recovery.HttpStack;
import org.ulpgc.tarantino.bench.run.EnvFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * A lab session seen from the operator machine (SPEC §2.4 and §9): {@code cluster/inventory.env} in the checkout, which
 * only a lab session writes, its {@code session.env}, and the cluster behind {@code TARANTINO_OPERATIONAL_URL}.
 * A run with an inventory is a lab run, and its manifest reads every node of it. A cluster that does not answer, as
 * before a deployment, leaves the nodes without workers and clock offsets. A node's clock is read from its first alive
 * worker that tells its time, as SPEC §9 allows, and a node none of whose workers answers has no offset.
 */
public record Lab(Path inventory, Path sessionEnv, ClusterApi cluster, Clock clock, Map<String, String> environment) {

    static final String SESSION_FILE = "session.env";
    static final Path SESSION_ENV = Path.of("tarantino", SESSION_FILE);
    static final String DESKTOP_HOME = "TARANTINO_HOME";

    private static final Logger LOGGER = LoggerFactory.getLogger(Lab.class);
    private static final String INTERFACE_PREFIX = "TARANTINO_INTERFACE_";
    private static final String NODE = "node";
    private static final String WORKER_ID = "worker_id";
    private static final String ALIVE = "alive";
    private static final String HOST = "host";
    private static final String PORT = "port";

    /** This operator machine's session, if it wrote its inventory. */
    public static Optional<Lab> ofOperator() {
        Map<String, String> environment = ToolEnvironment.current();
        return Optional.of(SessionInventory.FILE).filter(Files::exists)
                .map(inventory -> new Lab(inventory, sessionEnv(environment),
                        HttpClusterApi.of(HttpStack.operationalUrl(environment)), Clock.systemUTC(), environment));
    }

    /** {@code session.env} in the desktop service's {@code TARANTINO_HOME}, else in {@code ~/tarantino}, where {@code session.sh} wrote it. */
    static Path sessionEnv(Map<String, String> environment) {
        return Optional.ofNullable(environment.get(DESKTOP_HOME)).filter(home -> !home.isBlank()).map(home -> Path.of(home).resolve(SESSION_FILE))
                .orElseGet(() -> Path.of(System.getProperty("user.home")).resolve(SESSION_ENV));
    }

    LabSession session(String experiment, String runId) {
        return LabSession.read(sessionEnv, inventory, experiment, runId);
    }

    /** Every node of the inventory, with its lab interface, its workers and its clock offset at the start of the run. */
    List<NodeManifest> nodes(CommandRunner local) {
        Map<String, String> variables = EnvFile.read(inventory);
        List<JsonNode> workers = workers();
        return inventoryNodes().stream()
                .map(node -> {
                    List<JsonNode> workersOfNode = workersOf(node.name(), workers);
                    return NodeManifest.of(node, variables.get(INTERFACE_PREFIX + node.name()), local, workersOfNode,
                            clockOffset(workersOfNode));
                })
                .toList();
    }

    /** The same nodes with their clock offset at the end of the run. */
    List<NodeManifest> withClockOffsetsAtEnd(List<NodeManifest> nodes) {
        List<JsonNode> workers = workers();
        return nodes.stream().map(node -> node.withClockOffsetAtEnd(clockOffset(workersOf(node.name(), workers)))).toList();
    }

    /** The processes each node runs now, by node name. */
    Map<String, Map<String, ServiceConfiguration>> processes(CommandRunner local) {
        Optional<LabNodes> labNodes = LabNodes.bound();
        return inventoryNodes().stream().collect(Collectors.toMap(SessionInventory.Node::name,
                node -> labNodes.map(reached -> ServiceConfiguration.ofInspected(DockerState.tree(reached.facts(node.name())).path("containers")))
                        .orElseGet(() -> ServiceConfiguration.ofNodeContainers(new SshCommandRunner(node.sshDestination(), local))),
                (first, second) -> first, TreeMap::new));
    }

    private List<SessionInventory.Node> inventoryNodes() {
        return SessionInventory.read(inventory, environment).nodes();
    }

    private List<JsonNode> workers() {
        try {
            return cluster.workers();
        } catch (RuntimeException e) {
            LOGGER.warn("The cluster did not list its workers, so the nodes go without workers and clock offsets: {}", e.getMessage());
            return List.of();
        }
    }

    private static List<JsonNode> workersOf(String node, List<JsonNode> workers) {
        return workers.stream().filter(worker -> worker.path(NODE).asText().equals(node)).toList();
    }

    private ClockOffset clockOffset(List<JsonNode> workersOfNode) {
        return workersOfNode.stream()
                .filter(worker -> worker.path(ALIVE).asBoolean())
                .map(this::clockOffsetOf)
                .flatMap(Optional::stream)
                .findFirst()
                .orElse(null);
    }

    private Optional<ClockOffset> clockOffsetOf(JsonNode worker) {
        try {
            return Optional.of(ClockOffset.measure(clock, () -> cluster.now(worker.path(HOST).asText(), worker.path(PORT).asInt())));
        } catch (RuntimeException e) {
            LOGGER.warn("Worker {} did not tell its time, so its node's clock is read from another worker or left out: {}",
                    worker.path(WORKER_ID).asText(), e.getMessage());
            return Optional.empty();
        }
    }
}
