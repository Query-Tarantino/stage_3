package org.ulpgc.tarantino.devops.monitor.commands;

import org.ulpgc.tarantino.common.datalake.BookText;
import org.ulpgc.tarantino.devops.monitor.model.library.BookFacts;
import org.ulpgc.tarantino.devops.monitor.model.library.BookRecord;
import org.ulpgc.tarantino.devops.monitor.model.library.CopyAnswer;
import org.ulpgc.tarantino.devops.monitor.model.library.OpenedBook;
import org.ulpgc.tarantino.devops.monitor.model.library.UnreadableBookException;
import org.ulpgc.tarantino.devops.monitor.ports.BookCatalog;
import org.ulpgc.tarantino.devops.monitor.ports.DocumentPeers;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;

/**
 * Reads a downloaded book as a worker does (SPEC §4.6): the nodes of {@code locations} in their order, through an
 * alive worker of each, until a copy has the digest of {@code book_states}. Nothing comes from Gutenberg again.
 */
public final class ReadBook {

    private final BookCatalog catalog;
    private final DocumentPeers peers;
    private final BookFactsCache facts;

    public ReadBook(BookCatalog catalog, DocumentPeers peers, BookFactsCache facts) {
        this.catalog = catalog;
        this.peers = peers;
        this.facts = facts;
    }

    /** The book, {@link NoSuchElementException} when it is not downloaded, or {@link UnreadableBookException}. */
    public OpenedBook read(int bookId) {
        BookRecord book = catalog.find(bookId).filter(found -> BookRecord.READABLE.contains(found.status()))
                .orElseThrow(() -> new NoSuchElementException("Book " + bookId + " is not downloaded"));
        Map<String, List<String>> alive = peers.aliveWorkers();
        List<String> tried = new ArrayList<>();
        boolean everyNodeAnswered = true;
        for (String node : book.locations()) {
            List<String> workers = alive.getOrDefault(node, List.of());
            if (workers.isEmpty()) {
                tried.add(node + ": no alive worker");
                everyNodeAnswered = false;
                continue;
            }
            boolean nodeAnswered = false;
            for (String worker : workers) {
                CopyAnswer answer = peers.copy(worker, bookId);
                Optional<OpenedBook> opened = opened(book, node, answer, tried);
                if (opened.isPresent()) return opened.get();
                nodeAnswered |= !(answer instanceof CopyAnswer.Silent);
            }
            everyNodeAnswered &= nodeAnswered;
        }
        String lost = everyNodeAnswered && !book.locations().isEmpty() ? "; every node answered without a right copy: NOT_IN_DATALAKE" : "";
        throw new UnreadableBookException("No copy of book " + bookId + " could be read: " + String.join(", ", tried) + lost);
    }

    private Optional<OpenedBook> opened(BookRecord book, String node, CopyAnswer answer, List<String> tried) {
        return switch (answer) {
            case CopyAnswer.Silent silent -> {
                tried.add(node + ": " + silent.reason());
                yield Optional.empty();
            }
            case CopyAnswer.Missing missing -> {
                tried.add(node + ": 404");
                yield Optional.empty();
            }
            case CopyAnswer.Found found -> {
                if (!new BookText(book.bookId(), found.header(), found.body()).sha256().equals(book.sha256())) {
                    tried.add(node + ": another digest");
                    yield Optional.empty();
                }
                BookFacts fromHeader = BookFacts.fromHeader(found.header());
                BookFacts shown = book.published() ? facts.get(book.bookId()).orElse(fromHeader) : fromHeader;
                facts.put(book.bookId(), shown);
                yield Optional.of(new OpenedBook(book.bookId(), book.status(), book.published(), shown.title(), shown.author(),
                        shown.language(), found.header(), found.body(), book.sha256(), node));
            }
        };
    }
}
