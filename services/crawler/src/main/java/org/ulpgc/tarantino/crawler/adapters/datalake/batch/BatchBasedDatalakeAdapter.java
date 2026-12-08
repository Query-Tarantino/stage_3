package org.ulpgc.tarantino.crawler.adapters.datalake.batch;

import org.ulpgc.tarantino.common.datalake.DatalakePaths;
import org.ulpgc.tarantino.crawler.model.book.BookText;
import org.ulpgc.tarantino.crawler.model.book.StoredPaths;
import org.ulpgc.tarantino.crawler.ports.DatalakeStorage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/** Writes a book's header and body in the {@code batch} layout of the datalake, through a {@code .tmp} and an atomic rename (SPEC §4.6). */
public class BatchBasedDatalakeAdapter implements DatalakeStorage {

    private final DatalakePaths paths;

    public BatchBasedDatalakeAdapter(Path root) {
        this.paths = new DatalakePaths(root);
    }

    @Override
    public StoredPaths save(BookText book) {
        StoredPaths stored = paths(book.bookId());
        try {
            DatalakePaths.writeAtomically(stored.header(), book.header());
            DatalakePaths.writeAtomically(stored.body(), book.body());
            return stored;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public Optional<BookText> read(int bookId) {
        StoredPaths stored = paths(bookId);
        if (!Files.exists(stored.header()) || !Files.exists(stored.body())) {
            return Optional.empty();
        }
        try {
            return Optional.of(new BookText(bookId, Files.readString(stored.header()), Files.readString(stored.body())));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private StoredPaths paths(int bookId) {
        return new StoredPaths(paths.header(bookId), paths.body(bookId));
    }
}
