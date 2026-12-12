package org.ulpgc.tarantino.devops.monitor.model.library;

/** A book read from the first copy with its digest, and the node it came from (SPEC §14.6). */
public record OpenedBook(int bookId, String status, boolean published, String title, String author, String language,
                         String header, String body, String sha256, String node) {
}
