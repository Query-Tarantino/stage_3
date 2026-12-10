package org.ulpgc.tarantino.devops.monitor.commands;

import org.ulpgc.tarantino.devops.monitor.model.library.BookFacts;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** The facts of the books already seen, from a published book's route or from a header that was read (SPEC §14.6). */
public final class BookFactsCache {

    private final Map<Integer, BookFacts> facts = new ConcurrentHashMap<>();

    public Optional<BookFacts> get(int bookId) {
        return Optional.ofNullable(facts.get(bookId));
    }

    public void put(int bookId, BookFacts known) {
        facts.put(bookId, known);
    }
}
