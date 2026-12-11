package org.ulpgc.tarantino.devops.deployment.ports;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;

import java.util.List;
import java.util.function.Consumer;

/** The desktop services of a group's nodes, as its operator machine reaches them (SPEC §14.4 and §14.7). */
public interface NodeFleet {

    /** Starts a node operation on that member's computer: the id of its job. */
    String start(Member node, String groupId, OperationName operation, List<String> arguments);

    /** Waits until the job ends, giving every new line of its log: its exit code. */
    int await(Member node, String jobId, Consumer<String> lines) throws InterruptedException;

    /** Stops that job if it still runs. */
    void stop(Member node, String jobId);
}
