package org.ulpgc.tarantino.devops.deployment.commands;

import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentInputs;
import org.ulpgc.tarantino.devops.deployment.model.deploy.NodeAddress;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * The {@code node.env} of every node of a deployment, as SPEC §2.4 derives it: the first three nodes run MongoDB, the
 * Consul servers and {@code control}, the first two a gateway, and the first {@code TARANTINO_WORKER_NODES} their
 * workers. A group that has its three server nodes and not yet all its worker nodes runs the workers of the nodes it
 * has (SPEC §14.3).
 */
public final class PlanDeployment {

    public static final int SERVER_COUNT = 3;
    public static final int GATEWAY_COUNT = 2;
    public static final String WORKER_NODES = "TARANTINO_WORKER_NODES";
    public static final String WORKERS_PER_NODE = "TARANTINO_WORKERS_PER_NODE";
    public static final String PROFILES = "COMPOSE_PROFILES";
    private static final int SECOND_WORKER_NODES = 2;
    private static final int HAZELCAST_PORT = 5701;
    private static final int SECOND_HAZELCAST_PORT = 5702;
    private static final int MONGO_PORT = 27017;
    private static final String WORKER = "worker";

    /** Each node's variables, by node, in the order of {@code inputs.nodes()}. */
    public Map<String, Map<String, String>> plan(DeploymentInputs inputs) {
        int workerNodes = number(inputs, WORKER_NODES);
        if (inputs.nodes().size() < SERVER_COUNT) {
            throw new IllegalArgumentException(inputs.configuration() + " needs at least " + SERVER_COUNT + " nodes; there are " + inputs.nodes().size());
        }
        Map<String, String> shared = shared(inputs);
        Map<String, Map<String, String>> plan = new LinkedHashMap<>();
        IntStream.range(0, inputs.nodes().size()).forEach(index -> plan.put(inputs.nodes().get(index).node(),
                node(shared, inputs.nodes().get(index), profiles(index, workerNodes, number(inputs, WORKERS_PER_NODE)))));
        return plan;
    }

    private static Map<String, String> shared(DeploymentInputs inputs) {
        Map<String, String> shared = new TreeMap<>();
        inputs.sharedFiles().forEach(shared::putAll);
        shared.putAll(inputs.variants());
        List<NodeAddress> servers = inputs.nodes().subList(0, SERVER_COUNT);
        shared.put("COMPOSE_PROJECT_NAME", "tarantino");
        shared.put("IMAGE_TAG", inputs.imageTag());
        shared.put("TARANTINO_HAZELCAST", withPort(inputs.nodes(), HAZELCAST_PORT) + ","
                + withPort(inputs.nodes().subList(0, Math.min(SECOND_WORKER_NODES, inputs.nodes().size())), SECOND_HAZELCAST_PORT));
        shared.put("TARANTINO_MONGO_URI", mongoUri(servers.stream().map(NodeAddress::address).toList()));
        shared.put("CONSUL_JOIN", servers.stream().map(NodeAddress::address).collect(Collectors.joining(",")));
        return shared;
    }

    private static Map<String, String> node(Map<String, String> shared, NodeAddress node, List<String> profiles) {
        Map<String, String> variables = new LinkedHashMap<>(shared);
        variables.put(PROFILES, String.join(",", profiles));
        variables.put("TARANTINO_NODE", node.node());
        variables.put("TARANTINO_ADVERTISE_HOST", node.address());
        variables.put("CONSUL_ROLE", profiles.contains("consul-server") ? "server" : "client");
        return variables;
    }

    private static List<String> profiles(int index, int workerNodes, int workersPerNode) {
        List<String> profiles = new ArrayList<>(index < SERVER_COUNT ? List.of("mongo", "consul-server", "control") : List.of("consul-client"));
        if (index < GATEWAY_COUNT) {
            profiles.add("gateway");
        }
        if (index < workerNodes) {
            profiles.addAll(workerServices(workersPerNode));
        }
        return profiles;
    }

    /** {@code TARANTINO_MONGO_URI} for the replica set of these server addresses (SPEC §2.4). */
    public static String mongoUri(List<String> servers) {
        return "mongodb://" + servers.stream().map(server -> server + ":" + MONGO_PORT).collect(Collectors.joining(","))
                + "/tarantino?replicaSet=tarantino-rs&w=majority&readPreference=primary";
    }

    /** {@code worker}, {@code worker2}, …: the services of a node's workers in {@code cluster/compose.node.yml}. */
    public static List<String> workerServices(int workersPerNode) {
        return Stream.concat(Stream.of(WORKER), IntStream.rangeClosed(2, workersPerNode).mapToObj(number -> WORKER + number)).toList();
    }

    private static String withPort(List<NodeAddress> nodes, int port) {
        return nodes.stream().map(node -> node.address() + ":" + port).collect(Collectors.joining(","));
    }

    private static int number(DeploymentInputs inputs, String variable) {
        String value = inputs.configurationValues().get(variable);
        if (value == null || !value.matches("[1-9][0-9]*")) {
            throw new IllegalArgumentException("cluster/configurations/" + inputs.configuration() + ".env lacks " + variable);
        }
        return Integer.parseInt(value);
    }
}
