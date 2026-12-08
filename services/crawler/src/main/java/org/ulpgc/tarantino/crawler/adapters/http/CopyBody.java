package org.ulpgc.tarantino.crawler.adapters.http;

import org.ulpgc.tarantino.crawler.model.book.BookText;

/** The body of {@code PUT /internal/documents/{book_id}} (SPEC §6.8). */
record CopyBody(String header, String body, String sha256) {

    static CopyBody of(BookText document) {
        return new CopyBody(document.header(), document.body(), document.sha256());
    }
}
