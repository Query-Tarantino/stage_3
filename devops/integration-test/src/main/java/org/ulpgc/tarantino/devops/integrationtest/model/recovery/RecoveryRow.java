package org.ulpgc.tarantino.devops.integrationtest.model.recovery;

import java.util.List;
import java.util.Optional;

/**
 * A row of the process-failure matrix (SPEC §8.2): its number, its name, how the failure is caused and, for a crash, the
 * {@code TARANTINO_CRASH_AT} point, or for a pause, the book state it waits for.
 */
public record RecoveryRow(String number, String name, Failure failure, String argument) {

    public enum Failure { CRASH, PAUSE, CONTROL_LEADER, MONGO_STOPPED, QUERY_WORKER }

    public static final List<RecoveryRow> ROWS = List.of(
            crash("01", "crawler-after-claim", "crawler:after-claim"),
            crash("02", "crawler-after-datalake-write", "crawler:after-datalake-write"),
            crash("03", "crawler-after-replication", "crawler:after-replication"),
            crash("04", "crawler-after-downloaded", "crawler:after-downloaded"),
            crash("05", "crawler-after-dequeue", "crawler:after-dequeue"),
            crash("06", "indexer-after-dequeue", "indexer:after-dequeue"),
            crash("07", "indexer-during-batch-write", "indexer:during-batch-write"),
            crash("08", "indexer-after-publish", "indexer:after-publish"),
            crash("09", "indexer-after-mark", "indexer:after-mark"),
            new RecoveryRow("10", "worker-paused", Failure.PAUSE, "INDEXING"),
            new RecoveryRow("11", "control-leader-killed", Failure.CONTROL_LEADER, null),
            new RecoveryRow("12", "mongo-stopped", Failure.MONGO_STOPPED, null),
            new RecoveryRow("13", "query-worker-killed", Failure.QUERY_WORKER, null));

    /** The row named by its number, {@code 07}, or by the script it replaces, {@code 07-indexer-during-batch-write}. */
    public static Optional<RecoveryRow> named(String name) {
        return ROWS.stream().filter(row -> row.number().equals(name) || row.id().equals(name)).findFirst();
    }

    public String id() {
        return number + "-" + name;
    }

    private static RecoveryRow crash(String number, String name, String point) {
        return new RecoveryRow(number, name, Failure.CRASH, point);
    }
}
