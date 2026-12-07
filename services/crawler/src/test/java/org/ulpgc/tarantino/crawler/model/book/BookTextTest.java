package org.ulpgc.tarantino.crawler.model.book;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BookTextTest {

    private static final BookText ACCENTED = new BookText(5, "Título: Niño", "café");

    @Test
    void digestsTheUtf8BytesOfTheHeaderFollowedByTheBody() {
        assertEquals("3a85854f63c2b0f3a442524fced10f57fb3f4d5c5a83fa386255f4cf86759d23", ACCENTED.sha256());
    }

    @Test
    void countsTheUtf8BytesOfTheHeaderPlusTheBody() {
        assertEquals(19, ACCENTED.bytes());
    }
}
