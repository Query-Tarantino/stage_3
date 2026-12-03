package org.ulpgc.tarantino.common.config;

import org.ulpgc.tarantino.common.roles.RoleNames;

import java.util.Arrays;
import java.util.Optional;

/** The nine points of SPEC §8.2 where {@code TARANTINO_CRASH_AT} stops a worker, each named {@code <role>:<point>}. */
public enum CrashPoint {
    CRAWLER_AFTER_DEQUEUE(RoleNames.CRAWLER, "after-dequeue"),
    CRAWLER_AFTER_CLAIM(RoleNames.CRAWLER, "after-claim"),
    CRAWLER_AFTER_DATALAKE_WRITE(RoleNames.CRAWLER, "after-datalake-write"),
    CRAWLER_AFTER_REPLICATION(RoleNames.CRAWLER, "after-replication"),
    CRAWLER_AFTER_DOWNLOADED(RoleNames.CRAWLER, "after-downloaded"),
    INDEXER_AFTER_DEQUEUE(RoleNames.INDEXER, "after-dequeue"),
    INDEXER_DURING_BATCH_WRITE(RoleNames.INDEXER, "during-batch-write"),
    INDEXER_AFTER_PUBLISH(RoleNames.INDEXER, "after-publish"),
    INDEXER_AFTER_MARK(RoleNames.INDEXER, "after-mark");

    private static final String SEPARATOR = ":";

    private final String role;
    private final String point;

    CrashPoint(String role, String point) {
        this.role = role;
        this.point = point;
    }

    /** The value of {@code TARANTINO_CRASH_AT} that selects this point. */
    public String variableValue() {
        return role + SEPARATOR + point;
    }

    static Optional<CrashPoint> of(String value) {
        return Arrays.stream(values()).filter(crashPoint -> crashPoint.variableValue().equals(value)).findFirst();
    }
}
