package org.ulpgc.tarantino.bench.integrity;

import java.util.Optional;

/**
 * What one alive worker reports about its index (SPEC §6.8): whether {@code /ready/query} answered {@code 200}, the
 * {@code index_version} of {@code /internal/placement}, and its {@code local} counts or {@code grid.published_*} counts.
 */
public record InstanceIndex(String workerId, boolean ready, Optional<String> indexVersion, Optional<PublishedTotals> totals) {
}
