package org.ulpgc.tarantino.bench.integrity;

import java.time.Instant;
import java.util.List;

/**
 * The work part of {@code integrity.json} (SPEC §8.5): the documents and index updates acknowledged before
 * {@code recovered_at} that are not in the final state, the books in two published batches and the instances on an older
 * index version, both as the checks of step 7 found them, and how each book and batch of {@code held.json} ended. The
 * missing ones and the duplicated ones are data loss.
 */
public record WorkReport(Instant recoveredAt, List<Integer> missingDocuments, List<MissingIndexUpdate> missingIndexUpdates,
                         List<Integer> duplicated, List<String> stale, List<HeldOutcome> held, boolean dataLoss) {

    static WorkReport of(Instant recoveredAt, List<Integer> missingDocuments, List<MissingIndexUpdate> missingIndexUpdates,
                         List<Integer> duplicated, List<String> stale, List<HeldOutcome> held) {
        return new WorkReport(recoveredAt, missingDocuments, missingIndexUpdates, duplicated, stale, held,
                !missingDocuments.isEmpty() || !missingIndexUpdates.isEmpty() || !duplicated.isEmpty());
    }

    /** A published batch whose document is gone, or with books that are no longer {@code PUBLISHED}. */
    public record MissingIndexUpdate(String batchId, int generation, boolean batchFound, List<Integer> booksNotPublished) {
    }

    /**
     * How a book or batch of {@code held.json} ended: {@code finished_by_owner}, {@code taken_over} by another worker,
     * {@code retried_by_owner} after it lost it, or {@code unfinished}; with the worker and instant of the line that tells.
     */
    public record HeldOutcome(String entity, String id, String owner, String outcome, String worker, Instant at) {
    }
}
