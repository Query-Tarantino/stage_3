package org.ulpgc.tarantino.crawler.adapters.datalake.batch;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.crawler.model.book.StoredDocuments;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileVisitResult;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StoredBooksTest {

    private static final Path RENAMED_TEMPORARY = Path.of("datalake", "0", "908.body.txt.c422cb98.tmp");

    private final StoredBooks books = new StoredBooks(file -> Optional.of(new StoredDocuments(1, 10)));

    @Test
    void keepsWalkingPastATemporaryRenamedAfterItsFolderWasListed() throws IOException {
        FileVisitResult result = books.visitFileFailed(RENAMED_TEMPORARY, new NoSuchFileException(RENAMED_TEMPORARY.toString()));

        assertEquals(FileVisitResult.CONTINUE, result);
        assertEquals(StoredDocuments.NONE, books.stored());
    }

    @Test
    void stopsTheWalkOnAnyOtherFailure() {
        assertThrows(AccessDeniedException.class,
                () -> books.visitFileFailed(RENAMED_TEMPORARY, new AccessDeniedException(RENAMED_TEMPORARY.toString())));
    }
}
