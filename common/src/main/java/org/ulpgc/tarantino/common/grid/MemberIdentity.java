package org.ulpgc.tarantino.common.grid;

import com.hazelcast.cluster.Member;
import org.ulpgc.tarantino.common.model.WorkerIdentity;

/**
 * The worker and node of a Hazelcast member, which every member carries as its attributes: a task reports where it ran,
 * and {@code query} where a term lives (SPEC §4.2 and §11.3).
 */
public final class MemberIdentity {

    public static final String WORKER_ID = "worker_id";
    public static final String NODE = "node";

    private MemberIdentity() {
    }

    public static WorkerIdentity of(Member member) {
        return new WorkerIdentity(member.getAttribute(WORKER_ID), member.getAttribute(NODE));
    }
}
