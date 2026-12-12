package org.ulpgc.tarantino.bench.integrity;

import java.util.List;

/**
 * The index part of {@code integrity.json} (SPEC §8.5), for the {@code index_version} of {@code GET /index/status}:
 * the ready instances on another version, the instances of design {@code local} whose counts differ from the published
 * batches, in design {@code grid} whether every member reports that version and, only then, the members' summed counts,
 * and the published books an instance does not serve.
 */
public record IndexReport(String design, String indexVersion, PublishedTotals published, List<String> notReady,
                          List<String> stale, List<InstanceTotals> countsDiffer, boolean gridMembersAgree,
                          PublishedTotals gridTotals, List<BookNotServed> booksNotServed) {

    /** The counts one instance reported. */
    public record InstanceTotals(String workerId, PublishedTotals totals) {
    }

    /** A published book a ready instance did not answer {@code 200} for. */
    public record BookNotServed(String workerId, int bookId) {
    }
}
