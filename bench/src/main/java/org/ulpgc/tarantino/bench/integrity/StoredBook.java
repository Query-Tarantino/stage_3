package org.ulpgc.tarantino.bench.integrity;

import java.util.List;

/** A book in {@code DOWNLOADED}, {@code INDEXING} or {@code PUBLISHED}: the digest it recorded and its {@code locations}. */
public record StoredBook(int bookId, String sha256, List<String> locations) {

    public StoredBook {
        locations = List.copyOf(locations);
    }
}
