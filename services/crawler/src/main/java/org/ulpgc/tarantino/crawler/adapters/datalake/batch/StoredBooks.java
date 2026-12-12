package org.ulpgc.tarantino.crawler.adapters.datalake.batch;

import org.ulpgc.tarantino.crawler.model.book.StoredDocuments;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Optional;
import java.util.function.Function;

/**
 * Adds up the books of the datalake while walking it, and skips a file that is gone by the time the walk reads it, as a
 * temporary a writer renames between the walk listing its folder and reading its attributes (SPEC §4.6).
 */
class StoredBooks extends SimpleFileVisitor<Path> {

    private final Function<Path, Optional<StoredDocuments>> book;
    private StoredDocuments stored = StoredDocuments.NONE;

    StoredBooks(Function<Path, Optional<StoredDocuments>> book) {
        this.book = book;
    }

    @Override
    public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
        book.apply(file).ifPresent(found -> stored = stored.plus(found));
        return FileVisitResult.CONTINUE;
    }

    @Override
    public FileVisitResult visitFileFailed(Path file, IOException failure) throws IOException {
        if (failure instanceof NoSuchFileException) {
            return FileVisitResult.CONTINUE;
        }
        throw failure;
    }

    StoredDocuments stored() {
        return stored;
    }
}
