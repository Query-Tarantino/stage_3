package org.ulpgc.tarantino.bench.integrity;

import org.ulpgc.tarantino.bench.integrity.DocumentsCheck.BookCheck;
import org.ulpgc.tarantino.bench.integrity.DocumentsCheck.BookVerdict;

import java.util.List;

/**
 * The documents part of {@code integrity.json} (SPEC §8.5): how many books are {@code ok}, the ids of the rest by what
 * they are, and the corrupt copies. {@code corrupt}, {@code recorded_another_digest} and {@code lost} are data loss;
 * {@code inaccessible} must be empty once the recovery condition holds.
 */
public record DocumentsReport(long ok, List<Integer> underReplicated, List<Integer> inaccessible, List<Integer> lost,
                              List<CorruptCopy> corrupt, List<Integer> recordedAnotherDigest) {

    static DocumentsReport of(List<BookCheck> books) {
        return new DocumentsReport(books.stream().filter(book -> book.verdict() == BookVerdict.OK).count(),
                ids(books, BookVerdict.UNDER_REPLICATED), ids(books, BookVerdict.INACCESSIBLE), ids(books, BookVerdict.LOST),
                books.stream().flatMap(book -> book.corruptNodes().stream().map(node -> new CorruptCopy(book.bookId(), node))).toList(),
                books.stream().filter(BookCheck::recordedAnotherDigest).map(BookCheck::bookId).toList());
    }

    boolean hasDataLoss() {
        return !corrupt.isEmpty() || !recordedAnotherDigest.isEmpty() || !lost.isEmpty();
    }

    private static List<Integer> ids(List<BookCheck> books, BookVerdict verdict) {
        return books.stream().filter(book -> book.verdict() == verdict).map(BookCheck::bookId).toList();
    }

    /** A node's copy of a book with another digest. */
    public record CorruptCopy(int bookId, String node) {
    }
}
