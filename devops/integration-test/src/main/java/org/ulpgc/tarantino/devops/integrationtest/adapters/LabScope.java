package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.ulpgc.tarantino.bench.network.LabNodes;
import org.ulpgc.tarantino.common.config.NodeRequests;

import java.util.Optional;
import java.util.function.Supplier;

/** Runs {@code bench} and {@code checks} with the group's nodes bound, so they reach them through their desktop services (SPEC §14.7). */
final class LabScope {

    private LabScope() {
    }

    static <T> T with(Optional<GroupLabNodes> nodes, Supplier<T> body) {
        return nodes.map(bound -> ScopedValue.where(LabNodes.CURRENT, bound).where(NodeRequests.CURRENT, bound).call(body::get)).orElseGet(body);
    }
}
