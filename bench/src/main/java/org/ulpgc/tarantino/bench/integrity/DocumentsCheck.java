package org.ulpgc.tarantino.bench.integrity;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The documents part of {@code bench integrity} (SPEC §8.5): every node of a book's {@code locations} is asked for its
 * copy's digest, and the book is {@code ok} with as many good copies as §4.6 asks, {@code under_replicated} with fewer
 * but at least one, {@code inaccessible} with none while some copy is unreachable, and {@code lost} with none while no
 * copy is. A copy whose digest is not the one of {@code workload/documents.sha256} is {@code corrupt}, and so is a book
 * whose {@code book_states} recorded another digest.
 */
public final class DocumentsCheck {

    private final NodeDigests digests;
    private final Map<Integer, String> expectedDigests;
    private final int copiesAsked;

    public DocumentsCheck(NodeDigests digests, Map<Integer, String> expectedDigests, int copiesAsked) {
        this.digests = digests;
        this.expectedDigests = expectedDigests;
        this.copiesAsked = copiesAsked;
    }

    public DocumentsReport check(List<StoredBook> books) {
        return DocumentsReport.of(books.stream().map(this::checked).toList());
    }

    private BookCheck checked(StoredBook book) {
        String expected = expectedDigests.get(book.bookId());
        if (expected == null) {
            throw new IllegalStateException("Book " + book.bookId() + " is stored but missing from workload/documents.sha256:"
                    + " the reference is incomplete, so its copies cannot be judged");
        }
        Map<String, CopyState> copies = book.locations().stream().collect(Collectors.toMap(Function.identity(),
                node -> digests.copy(node, book.bookId(), expected), (first, second) -> first, LinkedHashMap::new));
        List<String> corruptNodes = copies.entrySet().stream()
                .filter(copy -> copy.getValue() == CopyState.CORRUPT)
                .map(Map.Entry::getKey)
                .toList();
        return new BookCheck(book.bookId(), verdict(copies), corruptNodes, !Objects.equals(expected, book.sha256()));
    }

    private BookVerdict verdict(Map<String, CopyState> copies) {
        long good = copies.values().stream().filter(copy -> copy == CopyState.OK).count();
        if (good >= copiesAsked) {
            return BookVerdict.OK;
        }
        if (good > 0) {
            return BookVerdict.UNDER_REPLICATED;
        }
        return copies.containsValue(CopyState.UNREACHABLE) ? BookVerdict.INACCESSIBLE : BookVerdict.LOST;
    }

    /** What one book's check found. */
    record BookCheck(int bookId, BookVerdict verdict, List<String> corruptNodes, boolean recordedAnotherDigest) {
    }

    /** A book by its good copies, as SPEC §8.5 names it. */
    enum BookVerdict {
        OK,
        UNDER_REPLICATED,
        INACCESSIBLE,
        LOST
    }
}
