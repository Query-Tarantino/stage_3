package org.ulpgc.tarantino.common.model;

import org.ulpgc.tarantino.common.hashing.Sha256;

import java.util.Collection;
import java.util.stream.Collectors;

/**
 * The name of a logical index state (SPEC §7): {@code g<generation>-b<batches>-<hash>}, where the hash is the first 8
 * hexadecimal characters of the SHA-256 of the batch ids, ascending and joined with commas. It depends only on which
 * batches are in the state, so {@code query}, the indexer's {@code GET /index/status} and {@code bench} compare it.
 */
public final class IndexVersion {

    private static final String SEPARATOR = ",";
    private static final int HASH_CHARACTERS = 8;

    private IndexVersion() {
    }

    public static String of(int generation, Collection<String> batchIds) {
        String sortedIds = batchIds.stream().sorted().collect(Collectors.joining(SEPARATOR));
        return "g%d-b%d-%s".formatted(generation, batchIds.size(), Sha256.hex(sortedIds).substring(0, HASH_CHARACTERS));
    }
}
