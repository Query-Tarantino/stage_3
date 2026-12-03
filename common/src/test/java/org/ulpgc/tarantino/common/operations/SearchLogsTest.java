package org.ulpgc.tarantino.common.operations;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.model.WorkerIdentity;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SearchLogsTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-21T10:10:00.031Z"), ZoneOffset.UTC);
    private static final WorkerIdentity N3 = new WorkerIdentity("n3-w1", "n3");

    @Test
    void writesATaskWithTheKeysOfTheSpecInTheirOrder() {
        assertEquals("task name=term-postings request_id=5f1c9e0a7b3d4c21 term=love postings=2311 took_us=412 "
                        + "at=2026-11-21T10:10:00.031Z worker=n3-w1 node=n3",
                new TaskLog(N3, CLOCK).line(TaskLog.TERM_POSTINGS, "5f1c9e0a7b3d4c21", "love", 2311, 412));
    }

    @Test
    void marksATaskWithoutRequestIdAsNotApplicable() {
        assertEquals("task name=local-postings request_id=- term=love postings=0 took_us=9 at=2026-11-21T10:10:00.031Z worker=n3-w1 node=n3",
                new TaskLog(N3, CLOCK).line(TaskLog.LOCAL_POSTINGS, null, "love", 0, 9));
    }

    @Test
    void writesAFinishedMigration() {
        assertEquals("migration event=finished planned=90 completed=90 took_ms=1840 at=2026-11-21T10:10:00.031Z worker=n3-w1 node=n3",
                new GridLog(N3, CLOCK).migrationLine(90, 90, 1840));
    }

    @Test
    void writesALostPartition() {
        assertEquals("partition-lost map=postings-g1 partition=113 at=2026-11-21T10:10:00.031Z worker=n3-w1 node=n3",
                new GridLog(N3, CLOCK).partitionLostLine("postings-g1", 113));
    }
}
