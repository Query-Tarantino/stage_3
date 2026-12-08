package org.ulpgc.tarantino.crawler.model.book;

import org.ulpgc.tarantino.common.datalake.DocumentDigest;

import java.nio.charset.StandardCharsets;

/** A Gutenberg book split into its header and its body, the two files of the datalake (SPEC §4.6). */
public record BookText(int bookId, String header, String body) {

    /** The document's {@code sha256} (SPEC §4.6). */
    public String sha256() {
        return DocumentDigest.of(header, body);
    }

    /** The UTF-8 bytes of its header plus its body, the {@code bytes} of {@code book_states} (SPEC §4.3). */
    public int bytes() {
        return header.getBytes(StandardCharsets.UTF_8).length + body.getBytes(StandardCharsets.UTF_8).length;
    }
}
