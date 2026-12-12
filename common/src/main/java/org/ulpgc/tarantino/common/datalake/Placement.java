package org.ulpgc.tarantino.common.datalake;

import org.ulpgc.tarantino.common.hashing.Sha256;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * The order in which nodes receive the copies of a book (SPEC §4.6): descending SHA-256 of the UTF-8 text
 * {@code <book_id>:<node>}, compared as lowercase hexadecimal. The crawler takes its copy targets from it and
 * {@code control} the target of its repair, so both get the same answer from the same nodes, whatever order they come in.
 */
public final class Placement {

    private static final String SEPARATOR = ":";

    private Placement() {
    }

    /** {@code nodes} in the order they receive copies of {@code bookId}; the caller leaves out the nodes that must not. */
    public static List<String> order(int bookId, Collection<String> nodes) {
        return nodes.stream()
                .distinct()
                .sorted(Comparator.comparing((String node) -> Sha256.hex(bookId + SEPARATOR + node)).reversed())
                .toList();
    }
}
