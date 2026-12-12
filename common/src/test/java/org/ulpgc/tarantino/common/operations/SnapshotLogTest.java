package org.ulpgc.tarantino.common.operations;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.model.WorkerIdentity;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SnapshotLogTest {

    @Test
    void writesTheKeysOfTheSpecInTheirOrder() {
        SnapshotLog log = new SnapshotLog(new WorkerIdentity("n2-w1", "n2"),
                Clock.fixed(Instant.parse("2026-11-21T10:06:00.250Z"), ZoneOffset.UTC));

        assertEquals("snapshot batch_id=6716f0c2a1b2c3d4e5f60718 generation=1 index_version=g1-b28-3f2a9c1e load_ms=412 "
                        + "at=2026-11-21T10:06:00.250Z worker=n2-w1 node=n2",
                log.line("6716f0c2a1b2c3d4e5f60718", 1, "g1-b28-3f2a9c1e", 412));
    }
}
