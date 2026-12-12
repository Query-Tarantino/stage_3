package org.ulpgc.tarantino.common.grid;

import com.hazelcast.partition.PartitionAware;

/**
 * The key of one term in one batch of {@code postings-g<n>} (SPEC §4.2). Its partition is chosen by {@code term} alone,
 * so every batch of a term lives on the member that owns the term.
 */
public record PostingKey(String term, String batchId) implements PartitionAware<String> {

    @Override
    public String getPartitionKey() {
        return term;
    }
}
