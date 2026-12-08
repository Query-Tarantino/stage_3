package org.ulpgc.tarantino.common.datalake;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GutenbergTextTest {

    private static final String RAW = """
            Title: Pride and Prejudice\r
            Author: Jane Austen\r
            \r
            *** START OF THE PROJECT GUTENBERG EBOOK PRIDE AND PREJUDICE ***\r
            \r
            It is a truth universally acknowledged.\r
            \r
            *** END OF THE PROJECT GUTENBERG EBOOK PRIDE AND PREJUDICE ***\r
            License text.\r
            """;

    @Test
    void splitsHeaderAndBodyDiscardingMarkersAndFooter() {
        BookText book = GutenbergText.split(1342, RAW).orElseThrow();

        assertEquals(1342, book.bookId());
        assertEquals("Title: Pride and Prejudice\nAuthor: Jane Austen", book.header());
        assertEquals("It is a truth universally acknowledged.", book.body());
    }

    @Test
    void acceptsLegacyThisMarkers() {
        String raw = "Header\n*** START OF THIS PROJECT GUTENBERG EBOOK X ***\nBody\n*** END OF THIS PROJECT GUTENBERG EBOOK X ***";

        assertEquals("Body", GutenbergText.split(1, raw).orElseThrow().body());
    }

    @Test
    void givesNothingWithoutBothMarkers() {
        assertTrue(GutenbergText.split(1, "no markers").isEmpty());
        assertTrue(GutenbergText.split(1, "Header\n*** START OF THE PROJECT GUTENBERG EBOOK X ***\nBody without its end").isEmpty());
    }
}
