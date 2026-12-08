package org.ulpgc.tarantino.bench.integrity;

import java.util.List;

/**
 * The states part of {@code integrity.json} (SPEC §8.5): the books not {@code PUBLISHED}, those in two {@code PUBLISHED}
 * batches of the current generation, and the {@code PUBLISHED} ones without a {@code PUBLISHED} batch of their generation.
 * Each list must be empty; the second is data loss as {@code duplicated}, and the third as {@code missing}, a book
 * acknowledged as indexed that no published batch holds.
 */
public record StatesReport(List<Integer> notPublished, List<Integer> inTwoPublishedBatches, List<Integer> publishedWithoutPublishedBatch) {

    static StatesReport of(MongoIntegrityReads reads, int currentGeneration) {
        return new StatesReport(reads.notPublished(), reads.inTwoPublishedBatches(currentGeneration), reads.publishedWithoutPublishedBatch());
    }

    boolean hasDataLoss() {
        return !inTwoPublishedBatches.isEmpty() || !publishedWithoutPublishedBatch.isEmpty();
    }
}
