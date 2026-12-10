package org.ulpgc.tarantino.devops.monitor.commands;

import org.ulpgc.tarantino.devops.monitor.model.library.BookFacts;
import org.ulpgc.tarantino.devops.monitor.model.library.BookRecord;
import org.ulpgc.tarantino.devops.monitor.model.library.CatalogEntry;
import org.ulpgc.tarantino.devops.monitor.model.library.CatalogPage;
import org.ulpgc.tarantino.devops.monitor.ports.BookCatalog;
import org.ulpgc.tarantino.devops.monitor.ports.PublishedBooks;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/** The catalog: the downloaded books in ascending order, with what is known of each (SPEC §14.6). */
public final class BrowseCatalog {

    public static final int LARGEST_PAGE = 100;

    private final BookCatalog catalog;
    private final PublishedBooks published;
    private final BookFactsCache facts;

    public BrowseCatalog(BookCatalog catalog, PublishedBooks published, BookFactsCache facts) {
        this.catalog = catalog;
        this.published = published;
        this.facts = facts;
    }

    public CatalogPage page(int offset, int limit, Optional<String> status) {
        if (offset < 0 || limit < 1 || limit > LARGEST_PAGE) {
            throw new IllegalArgumentException("offset must be 0 or more and limit between 1 and " + LARGEST_PAGE);
        }
        Set<String> statuses = status.map(Set::of).orElse(BookRecord.READABLE);
        if (!BookRecord.READABLE.containsAll(statuses)) {
            throw new IllegalArgumentException("status is DOWNLOADED, INDEXING or PUBLISHED: " + status.orElse(""));
        }
        List<CatalogEntry> books = catalog.page(statuses, offset, limit).parallelStream().map(book -> CatalogEntry.of(book, facts(book))).toList();
        return new CatalogPage(catalog.count(statuses), offset, limit, books);
    }

    private BookFacts facts(BookRecord book) {
        Optional<BookFacts> known = facts.get(book.bookId());
        if (known.isPresent() || !book.published()) {
            return known.orElse(BookFacts.UNKNOWN);
        }
        Optional<BookFacts> fromIndex = published.facts(book.bookId());
        fromIndex.ifPresent(found -> facts.put(book.bookId(), found));
        return fromIndex.orElse(BookFacts.UNKNOWN);
    }
}
