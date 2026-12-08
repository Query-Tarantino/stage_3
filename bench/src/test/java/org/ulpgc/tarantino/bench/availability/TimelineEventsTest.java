package org.ulpgc.tarantino.bench.availability;


import org.ulpgc.tarantino.bench.logs.RunNodes;
import org.ulpgc.tarantino.bench.logs.WorkerTransition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.bench.fault.FaultRun;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TimelineEventsTest {

    private static final Instant FAILED_AT = Instant.parse("2026-12-09T10:00:10.400Z");
    private static final Instant RESTORED_AT = Instant.parse("2026-12-09T10:00:20Z");
    private static final FaultRun FAULT = new FaultRun("F1-one-node", "local", "W4", List.of("n3"), "stop", true, FAILED_AT, RESTORED_AT, null);

    @TempDir
    Path run;

    @Test
    void putsEachEventInTheSecondItHappened() {
        List<String> logLines = List.of(
                "control-1  | 2026-12-09T10:00:12.100Z [main] INFO LeaderLog - leader holder=control-n2 from=FOLLOWER to=LEADER term=4 at=2026-12-09T10:00:12.100Z node=n2",
                "worker-1  | 2026-12-09T10:00:10.900Z [main] INFO GridLog - partition-lost map=postings-g1 partition=113 at=2026-12-09T10:00:10.900Z worker=n1-w1 node=n1",
                "worker-1  | 2026-12-09T10:00:13Z [hz] INFO cluster - the leader of the partition table moved at 10:00:13",
                "worker-1  | 2026-12-09T10:00:14.000Z [pool-2] INFO TransitionLog - transition entity=book id=1342 from=QUEUED to=DOWNLOADING batch_id=- generation=- enqueued_at=- at=2026-12-09T10:00:14.000Z worker=n1-w1 node=n1",
                "worker-1  | 2026-12-09T10:00:14.500Z [pool-2] INFO TransitionLog - transition entity=book id=7 from=QUEUED to=DOWNLOADING batch_id=- generation=- enqueued_at=- at=2026-12-09T10:00:14.500Z worker=n1-w1 node=n1");
        RunNodes nodes = RunNodes.of(run);

        TimelineEvents events = TimelineEvents.of(logLines, WorkerTransition.of(logLines, nodes), Set.of("1342"), FAULT, nodes);

        assertEquals("fault nodes=n3 kind=stop; partition-lost map=postings-g1 partition=113 worker=n1-w1 node=n1", events.of(second("10:00:10")));
        assertEquals("leader holder=control-n2 from=FOLLOWER to=LEADER term=4 node=n2", events.of(second("10:00:12")));
        assertEquals("", events.of(second("10:00:13")));
        assertEquals("claim book=1342 to=DOWNLOADING worker=n1-w1", events.of(second("10:00:14")));
        assertEquals("restore nodes=n3", events.of(second("10:00:20")));
    }

    private static Instant second(String time) {
        return Instant.parse("2026-12-09T" + time + "Z");
    }
}
