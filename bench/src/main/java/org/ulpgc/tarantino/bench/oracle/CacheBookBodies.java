package org.ulpgc.tarantino.bench.oracle;

import org.ulpgc.tarantino.bench.corpus.CorpusCache;
import org.ulpgc.tarantino.common.datalake.BookText;
import org.ulpgc.tarantino.common.datalake.GutenbergText;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.SortedMap;

/**
 * The body of each book of the corpus cache, split from its text with the crawler's own split (SPEC §4.6 and §9). A
 * book of the corpus that is not in the cache, or that has no markers, stops the oracle: leaving it out would change
 * {@code N} and every expected answer with it.
 */
public final class CacheBookBodies implements BookBodies {

    private final SortedMap<Integer, Path> texts;

    public CacheBookBodies(CorpusCache cache) {
        this.texts = cache.texts();
    }

    @Override
    public String body(int bookId) {
        Path text = Optional.ofNullable(texts.get(bookId))
                .orElseThrow(() -> new IllegalStateException("The corpus cache has no text of book " + bookId));
        return GutenbergText.split(bookId, read(text))
                .map(BookText::body)
                .orElseThrow(() -> new IllegalStateException("Book " + bookId + " of the corpus cache has no Gutenberg markers"));
    }

    private static String read(Path text) {
        try {
            return Files.readString(text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
