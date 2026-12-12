package org.ulpgc.tarantino.indexer.model.rebuild;

import java.time.Instant;

/**
 * {@code GET /index/status} (SPEC §6.5), all for the current generation. {@code lastUpdate} is null before its first
 * published batch, {@code indexSizeMb} while a member of design {@code grid} has not reported its share, and
 * {@code rebuild} while no rebuild is {@code RUNNING}.
 */
public record IndexStatus(String design, int generation, String indexVersion, long booksIndexed, long batchesPublished,
                          Instant lastUpdate, Double indexSizeMb, boolean degraded, RebuildProgress rebuild) {
}
