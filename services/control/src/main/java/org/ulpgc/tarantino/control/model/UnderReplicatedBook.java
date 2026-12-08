package org.ulpgc.tarantino.control.model;

import java.util.List;

/** A book whose documents are on fewer nodes than SPEC §4.6 asks, with its digest and its {@code locations} in order. */
public record UnderReplicatedBook(int bookId, String sha256, List<String> locations) {

    public UnderReplicatedBook {
        locations = List.copyOf(locations);
    }
}
