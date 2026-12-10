package org.ulpgc.tarantino.frontend.ports;

import org.ulpgc.tarantino.frontend.model.library.BookFacts;

import java.util.Optional;

/** {@code GET /books/{book_id}} through a gateway of the group (SPEC §6.1). */
public interface PublishedBooks {

    Optional<BookFacts> facts(int bookId);
}
