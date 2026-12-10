package org.ulpgc.tarantino.frontend.ports;

import org.ulpgc.tarantino.frontend.model.library.BookRecord;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/** The group's {@code book_states} (SPEC §5). */
public interface BookCatalog {

    long count(Set<String> statuses);

    List<BookRecord> page(Set<String> statuses, int offset, int limit);

    Optional<BookRecord> find(int bookId);
}
