package org.ulpgc.tarantino.devops.monitor.model.library;

/** A row of the catalog (SPEC §14.6). */
public record CatalogEntry(int bookId, String status, boolean readable, boolean published, String title, String author, String language) {

    public static CatalogEntry of(BookRecord book, BookFacts facts) {
        return new CatalogEntry(book.bookId(), book.status(), true, book.published(), facts.title(), facts.author(), facts.language());
    }
}
