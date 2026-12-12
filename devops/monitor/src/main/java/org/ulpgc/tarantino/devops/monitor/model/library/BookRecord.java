package org.ulpgc.tarantino.devops.monitor.model.library;

import java.util.List;
import java.util.Set;

/** A book of {@code book_states} as the library reads it: its state, its digest and the nodes with a copy (SPEC §5 and §14.6). */
public record BookRecord(int bookId, String status, String sha256, List<String> locations) {

    public static final String PUBLISHED = "PUBLISHED";
    public static final Set<String> READABLE = Set.of("DOWNLOADED", "INDEXING", PUBLISHED);

    public BookRecord {
        locations = locations == null ? List.of() : List.copyOf(locations);
    }

    public boolean published() {
        return PUBLISHED.equals(status);
    }
}
