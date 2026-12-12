package org.ulpgc.tarantino.devops.monitor.commands;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.datalake.BookText;
import org.ulpgc.tarantino.devops.monitor.model.library.BookRecord;
import org.ulpgc.tarantino.devops.monitor.model.library.CopyAnswer;
import org.ulpgc.tarantino.devops.monitor.model.library.OpenedBook;
import org.ulpgc.tarantino.devops.monitor.model.library.UnreadableBookException;
import org.ulpgc.tarantino.devops.monitor.ports.BookCatalog;
import org.ulpgc.tarantino.devops.monitor.ports.DocumentPeers;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReadBookTest {

    private static final String HEADER = "Title: Pride and Prejudice\nAuthor: Jane Austen\nLanguage: English\n";
    private static final String BODY = "It is a truth universally acknowledged.\n\nChapter 2\n";
    private static final String DIGEST = new BookText(1342, HEADER, BODY).sha256();

    @Test
    void readsTheFirstNodeWithTheRightDigestSkippingADeadNodeAndAnotherDigest() {
        ReadBook reader = reader("DOWNLOADED", List.of("n1", "n2", "n3"), Map.of("n2", List.of("10.0.0.12:7000"), "n3", List.of("10.0.0.13:7000")),
                Map.of("10.0.0.12:7000", new CopyAnswer.Found(HEADER, BODY + "changed"), "10.0.0.13:7000", new CopyAnswer.Found(HEADER, BODY)));

        OpenedBook book = reader.read(1342);

        assertEquals("n3", book.node());
        assertEquals("Pride and Prejudice", book.title());
        assertEquals("Jane Austen", book.author());
        assertFalse(book.published());
        assertEquals(BODY, book.body());
    }

    @Test
    void callsTheBookNotInDatalakeOnlyWhenEveryNodeAnswered() {
        ReadBook answered = reader("PUBLISHED", List.of("n1", "n2"), Map.of("n1", List.of("a:7000"), "n2", List.of("b:7000")),
                Map.of("a:7000", new CopyAnswer.Missing(), "b:7000", new CopyAnswer.Found(HEADER, "other")));
        ReadBook silent = reader("PUBLISHED", List.of("n1", "n2"), Map.of("n1", List.of("a:7000"), "n2", List.of("b:7000")),
                Map.of("a:7000", new CopyAnswer.Missing(), "b:7000", new CopyAnswer.Silent("no answer within 5 s")));

        String lost = assertThrows(UnreadableBookException.class, () -> answered.read(1342)).getMessage();
        String unreachable = assertThrows(UnreadableBookException.class, () -> silent.read(1342)).getMessage();

        assertTrue(lost.contains("n1: 404") && lost.contains("n2: another digest") && lost.contains("NOT_IN_DATALAKE"), lost);
        assertTrue(unreachable.contains("n2: no answer within 5 s") && !unreachable.contains("NOT_IN_DATALAKE"), unreachable);
    }

    @Test
    void triesAnotherWorkerOnTheSameNode() {
        ReadBook reader = reader("DOWNLOADED", List.of("n1"), Map.of("n1", List.of("first", "second")),
                Map.of("first", new CopyAnswer.Silent("no answer"), "second", new CopyAnswer.Found(HEADER, BODY)));

        assertEquals(BODY, reader.read(1342).body());
    }

    @Test
    void refusesABookThatIsNotDownloaded() {
        ReadBook reader = reader("QUEUED", List.of(), Map.of(), Map.of());

        assertThrows(NoSuchElementException.class, () -> reader.read(1342));
    }

    private static ReadBook reader(String status, List<String> locations, Map<String, List<String>> alive, Map<String, CopyAnswer> answers) {
        BookRecord record = new BookRecord(1342, status, DIGEST, locations);
        BookCatalog catalog = new BookCatalog() {
            @Override
            public long count(Set<String> statuses) {
                return 1;
            }

            @Override
            public List<BookRecord> page(Set<String> statuses, int offset, int limit) {
                return List.of(record);
            }

            @Override
            public Optional<BookRecord> find(int bookId) {
                return Optional.of(record);
            }
        };
        DocumentPeers peers = new DocumentPeers() {
            @Override
            public Map<String, List<String>> aliveWorkers() {
                return alive;
            }

            @Override
            public CopyAnswer copy(String worker, int bookId) {
                return answers.get(worker);
            }
        };
        return new ReadBook(catalog, peers, new BookFactsCache());
    }
}
