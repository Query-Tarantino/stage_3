package org.ulpgc.tarantino.devops.monitor;

import org.ulpgc.tarantino.devops.deployment.model.node.NodeAction;

/** {@code monitor.node-logs <process>}: the {@code docker compose logs} of one process of this node (SPEC §14.7). */
public final class NodeLogs {

    public static final NodeAction ACTION = NodeAction.reading("monitor.node-logs", "logs", "--no-color", "--timestamps");

    private NodeLogs() {
    }
}
