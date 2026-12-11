package org.ulpgc.tarantino.bench.network;

import java.util.Optional;

/**
 * The nodes of the session as the desktop service reaches them, through their own desktop services (SPEC §14.7), bound
 * while it runs {@code bench} in its JVM. Unbound, {@code bench} reaches them over SSH as the inventory says.
 */
public interface LabNodes {

    ScopedValue<LabNodes> CURRENT = ScopedValue.newInstance();

    /** What {@code deployment.node-facts} printed on that node: one JSON object. */
    String facts(String node);

    /** That node as one end of a link measure, running {@code bench network-server} and {@code network-client} itself. */
    Computer endpoint(String node, String address);

    static Optional<LabNodes> bound() {
        return CURRENT.isBound() ? Optional.of(CURRENT.get()) : Optional.empty();
    }
}
