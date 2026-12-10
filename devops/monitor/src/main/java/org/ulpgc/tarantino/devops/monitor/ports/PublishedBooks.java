package org.ulpgc.tarantino.devops.monitor.ports;

import org.ulpgc.tarantino.devops.monitor.model.library.BookFacts;

import java.util.Optional;

/** {@code GET /books/{book_id}} through a gateway of the group (SPEC §6.1). */
public interface PublishedBooks {

    Optional<BookFacts> facts(int bookId);
}
