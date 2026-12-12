package org.ulpgc.tarantino.devops.monitor;

import org.ulpgc.tarantino.devops.deployment.model.node.NodeAction;

import java.util.List;

/**
 * The node operations {@code monitor.status} reads each node with, the commands {@code cluster/status.sh} ran over SSH
 * (SPEC §2.4, §14.7): its processes, the replica set, the Consul members and the worker registry, each read inside the
 * node's own containers.
 */
public final class NodeStatus {

    public static final NodeAction PROCESSES = NodeAction.readingNode("monitor.node-processes",
            "--profile", "*", "ps", "--all", "--format", "{{.Service}}\t{{.Status}}");
    public static final NodeAction REPLICA_SET = NodeAction.readingNode("monitor.replica-set",
            "exec", "-T", "mongo", "mongosh", "--quiet", "--eval", "rs.status().members.forEach(member => print(member.name, member.stateStr))");
    public static final NodeAction CONSUL_MEMBERS = NodeAction.readingNode("monitor.consul-members", "exec", "-T", "consul", "consul", "members");
    public static final NodeAction CONTROL_WORKERS = NodeAction.readingNode("monitor.control-workers",
            "exec", "-T", "control", "curl", "-fsS", "http://localhost:7004/control/workers");
    public static final List<NodeAction> ACTIONS = List.of(PROCESSES, REPLICA_SET, CONSUL_MEMBERS, CONTROL_WORKERS);

    private NodeStatus() {
    }
}
