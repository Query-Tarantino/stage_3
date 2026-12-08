package org.ulpgc.tarantino.crawler.adapters.datalake.batch;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.datalake.DatalakePaths;
import org.ulpgc.tarantino.crawler.model.book.BookText;
import org.ulpgc.tarantino.crawler.model.book.StoredDocuments;
import org.ulpgc.tarantino.crawler.model.book.StoredPaths;
import org.ulpgc.tarantino.crawler.ports.DatalakeStorage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BatchBasedDatalakeAdapterTest {

    @TempDir
    Path root;

    @Test
    void groupsBooksByThousands() {
        StoredPaths paths = new BatchBasedDatalakeAdapter(root).save(new BookText(64317, "header", "body"));

        assertEquals(new StoredPaths(root.resolve("64/64317.header.txt"), root.resolve("64/64317.body.txt")), paths);
    }

    @Test
    void readsStoredBooksOnly() {
        DatalakeStorage datalake = new BatchBasedDatalakeAdapter(root);
        BookText book = new BookText(5, "Título: Niño", "café");
        datalake.save(book);

        assertEquals(Optional.of(book), datalake.read(5));
        assertTrue(datalake.read(6).isEmpty());
    }

    @Test
    void doesNotCountABookWhoseHeaderIsMissing() throws IOException {
        DatalakeStorage datalake = new BatchBasedDatalakeAdapter(root);
        Files.delete(datalake.save(new BookText(5, "header", "body")).header());

        assertTrue(datalake.read(5).isEmpty());
    }

    @Test
    void countsTheBooksItHoldsWithBothFilesAndTheirBytes() throws IOException {
        BatchBasedDatalakeAdapter datalake = new BatchBasedDatalakeAdapter(root);
        BookText first = new BookText(5, "Título: Niño", "café");
        BookText second = new BookText(64317, "header", "body");
        datalake.save(first);
        datalake.save(second);
        Files.delete(datalake.save(new BookText(7, "header", "body")).body());
        Files.writeString(DatalakePaths.temporary(root.resolve("0/8.header.txt")), "header");

        assertEquals(new StoredDocuments(2, first.bytes() + second.bytes()), datalake.stored());
    }

    @Test
    void holdsNothingBeforeItsFirstBook() {
        assertEquals(StoredDocuments.NONE, new BatchBasedDatalakeAdapter(root.resolve("datalake")).stored());
    }
}
