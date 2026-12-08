package org.ulpgc.tarantino.crawler.commands;

import org.ulpgc.tarantino.common.model.BookErrorCode;
import org.ulpgc.tarantino.crawler.model.book.BookText;

/** The document of a book as this node holds it, or the {@code error_code} why it is not stored (SPEC §4.5 and §4.6). */
public record IngestResult(int bookId, BookText document, BookErrorCode failure) {

    public static IngestResult success(BookText document) {
        return new IngestResult(document.bookId(), document, null);
    }

    public static IngestResult failure(int bookId, BookErrorCode reason) {
        return new IngestResult(bookId, null, reason);
    }

    public boolean succeeded() {
        return failure == null;
    }
}
