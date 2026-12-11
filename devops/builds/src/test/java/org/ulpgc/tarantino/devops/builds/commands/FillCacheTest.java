package org.ulpgc.tarantino.devops.builds.commands;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.builds.ports.BookSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FillCacheTest {

    private static final String BOOK = "*** START OF THE PROJECT GUTENBERG EBOOK X ***\ntext\n*** END OF THE PROJECT GUTENBERG EBOOK X ***\n";

    @TempDir
    Path root;

    private final List<String> printed = new ArrayList<>();
    private final AtomicInteger failures = new AtomicInteger();

    private final BookSource collection = bookId -> switch (bookId) {
        case 2 -> Optional.empty();
        case 3 -> Optional.of("no markers".getBytes(StandardCharsets.UTF_8));
        case 4 -> {
            failures.incrementAndGet();
            throw new IOException("HTTP 503");
        }
        default -> Optional.of(BOOK.getBytes(StandardCharsets.UTF_8));
    };

    @Test
    void keepsTheFirstDownloadableBooksSkipsTheRestAndMirrorsThem() throws Exception {
        Path candidates = Files.writeString(root.resolve("ids.txt"), "1\n2\n3\n4\n5\n6\n7\n");
        Files.createDirectories(root.resolve("benchmarks/mirror/99"));

        assertEquals(0, new FillCache(collection, root.resolve("benchmarks")).fill(candidates, Optional.of(3), 4, printed::add));

        assertTrue(Files.exists(root.resolve("benchmarks/cache/1.txt")));
        assertTrue(Files.exists(root.resolve("benchmarks/cache/5.txt")));
        assertEquals(List.of("2", "3"), Files.readAllLines(root.resolve("benchmarks/cache/skipped.txt")).stream().sorted().toList());
        assertEquals(BOOK, Files.readString(root.resolve("benchmarks/mirror/6/pg6.txt")));
        assertFalse(Files.exists(root.resolve("benchmarks/mirror/99")));
        assertTrue(printed.getLast().startsWith("Corpus ready: 3 books"), printed.getLast());
    }

    @Test
    void failsWhenTheCandidatesHaveTooFewDownloadableBooks() throws Exception {
        Path candidates = Files.writeString(root.resolve("ids.txt"), "1\n2\n3\n");

        assertEquals(1, new FillCache(collection, root.resolve("benchmarks")).fill(candidates, Optional.empty(), 2, printed::add));
        assertEquals("ids.txt has fewer than 3 downloadable books", printed.getLast());
    }

    @Test
    void leavesABookThatFailsForTheNextRunAndEndsWithAnError() throws Exception {
        Path candidates = Files.writeString(root.resolve("ids.txt"), "1\n4\n");

        assertEquals(1, new FillCache(collection, root.resolve("benchmarks")).fill(candidates, Optional.empty(), 2, printed::add));
        assertEquals(1, failures.get());
        assertEquals("1 books could not be read now; run again to ask for them again", printed.getLast());
        assertTrue(Files.exists(root.resolve("benchmarks/cache/1.txt")));
    }
}
