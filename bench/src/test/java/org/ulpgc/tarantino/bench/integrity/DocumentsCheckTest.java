package org.ulpgc.tarantino.bench.integrity;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DocumentsCheckTest {

    private static final int TWO_COPIES = 2;
    private static final String DIGEST = "9f2c41e1";
    private static final Map<String, CopyState> COPIES = Map.ofEntries(
            Map.entry("1:n1", CopyState.OK),
            Map.entry("1:n2", CopyState.OK),
            Map.entry("2:n1", CopyState.OK),
            Map.entry("2:n2", CopyState.ABSENT),
            Map.entry("3:n1", CopyState.UNREACHABLE),
            Map.entry("3:n2", CopyState.ABSENT),
            Map.entry("4:n1", CopyState.OK),
            Map.entry("4:n2", CopyState.CORRUPT),
            Map.entry("5:n1", CopyState.ABSENT),
            Map.entry("5:n2", CopyState.CORRUPT),
            Map.entry("6:n1", CopyState.OK),
            Map.entry("6:n2", CopyState.OK));

    @Test
    void classifiesOneBookOfEachKind() {
        DocumentsReport report = check(Map.of(1, DIGEST, 2, DIGEST, 3, DIGEST, 4, DIGEST, 5, DIGEST, 6, DIGEST));

        assertEquals(2, report.ok());
        assertEquals(List.of(2, 4), report.underReplicated());
        assertEquals(List.of(3), report.inaccessible());
        assertEquals(List.of(5), report.lost());
        assertEquals(List.of(new DocumentsReport.CorruptCopy(4, "n2"), new DocumentsReport.CorruptCopy(5, "n2")), report.corrupt());
        assertTrue(report.hasDataLoss());
    }

    @Test
    void aBookThatRecordedAnotherDigestIsCorruptEvenWithGoodCopies() {
        DocumentsReport report = new DocumentsCheck((node, bookId, expected) -> CopyState.OK, Map.of(6, "another"), TWO_COPIES)
                .check(List.of(new StoredBook(6, DIGEST, List.of("n1", "n2"))));

        assertEquals(List.of(6), report.recordedAnotherDigest());
        assertTrue(report.hasDataLoss());
    }

    @Test
    void refusesABookMissingFromTheReferenceInsteadOfCallingItCorrupt() {
        DocumentsCheck check = new DocumentsCheck((node, bookId, expected) -> CopyState.OK, Map.of(), TWO_COPIES);

        assertThrows(IllegalStateException.class, () -> check.check(List.of(new StoredBook(6, DIGEST, List.of("n1", "n2")))));
    }

    @Test
    void anInaccessibleOrUnderReplicatedBookIsNotDataLoss() {
        DocumentsReport report = new DocumentsCheck((node, bookId, expected) -> COPIES.get(bookId + ":" + node), Map.of(2, DIGEST, 3, DIGEST),
                TWO_COPIES).check(List.of(book(2), book(3)));

        assertFalse(report.hasDataLoss());
    }

    private DocumentsReport check(Map<Integer, String> expected) {
        return new DocumentsCheck((node, bookId, expectedSha256) -> COPIES.get(bookId + ":" + node), expected, TWO_COPIES)
                .check(List.of(book(1), book(2), book(3), book(4), book(5), book(6)));
    }

    private static StoredBook book(int bookId) {
        return new StoredBook(bookId, DIGEST, List.of("n1", "n2"));
    }
}
