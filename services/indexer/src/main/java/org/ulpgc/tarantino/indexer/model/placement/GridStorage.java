package org.ulpgc.tarantino.indexer.model.placement;

import java.util.List;

/**
 * What this worker's Hazelcast member physically holds of the current generation in design {@code grid} (SPEC §6.8):
 * the members by ascending {@code worker_id}, whether the cluster is safe, the partitions it owns, and the entries and
 * memory of both index maps, owned and as backups, in MiB with one decimal.
 */
public record GridStorage(List<String> members, boolean clusterSafe, int partitionsOwned, long entriesOwned,
                          long entriesBackup, long metadataOwned, long metadataBackup, double ownedCostMb,
                          double backupCostMb) {
}
