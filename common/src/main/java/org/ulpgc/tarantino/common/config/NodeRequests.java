package org.ulpgc.tarantino.common.config;

import java.io.IOException;
import java.util.Optional;

/**
 * Requests sent from inside a node's container through the node's desktop service (SPEC §14.7), bound while the
 * desktop service runs {@code checks} in its JVM. Unbound, {@code checks} sends them over SSH as the inventory says.
 */
public interface NodeRequests {

    ScopedValue<NodeRequests> CURRENT = ScopedValue.newInstance();

    /** What {@code curl -isS <url>} printed inside that process of that node: the status line, the headers and the body. */
    String getInside(String node, String process, String url) throws IOException;

    static Optional<NodeRequests> bound() {
        return CURRENT.isBound() ? Optional.of(CURRENT.get()) : Optional.empty();
    }
}
