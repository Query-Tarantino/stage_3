package org.ulpgc.tarantino.crawler.model.book;

/** A copy of a document as the node that holds it answers for it (SPEC §6.8): the book, the node, its digest and size. */
public record NodeCopy(int bookId, String node, String sha256, int bytes) {
}
