package org.ulpgc.tarantino.bench.integrity;

/** {@code GET /internal/documents/{book_id}/digest} on the workers of one node (SPEC §6.8). */
@FunctionalInterface
public interface NodeDigests {

    CopyState copy(String node, int bookId, String expectedSha256);
}
