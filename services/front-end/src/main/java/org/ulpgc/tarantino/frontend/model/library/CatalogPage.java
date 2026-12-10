package org.ulpgc.tarantino.frontend.model.library;

import java.util.List;

/** One page of the catalog (SPEC §14.6). */
public record CatalogPage(long total, int offset, int limit, List<CatalogEntry> books) {

    public CatalogPage {
        books = List.copyOf(books);
    }
}
