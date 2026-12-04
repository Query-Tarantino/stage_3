package org.ulpgc.tarantino.control.commands;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.operations.LeaderLog;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LeadershipCommandTest {

    private final List<String> lines = new ArrayList<>();
    private int takeOvers;

    @Test
    void takingTheLeadershipWritesItsLineAndStartsOneTakeOver() {
        LeadershipCommand leadership = beats(new ScriptedLeaderLease().leads(1).leads(1).leads(1), 3);

        assertEquals(List.of("took 1"), lines);
        assertEquals(1, takeOvers);
        assertEquals(OptionalInt.of(1), leadership.leadingTerm());
    }

    @Test
    void losingTheLeadershipWritesItsLine() {
        LeadershipCommand leadership = beats(new ScriptedLeaderLease().leads(1).follows(), 2);

        assertEquals(List.of("took 1", "lost 1"), lines);
        assertEquals(OptionalInt.empty(), leadership.leadingTerm());
    }

    @Test
    void aFollowerWritesNothingAndTakesNothingOver() {
        beats(new ScriptedLeaderLease().follows().follows(), 2);

        assertEquals(List.of(), lines);
        assertEquals(0, takeOvers);
    }

    @Test
    void aNewTermEndsTheOldOneFirst() {
        beats(new ScriptedLeaderLease().leads(1).leads(3), 2);

        assertEquals(List.of("took 1", "lost 1", "took 3"), lines);
        assertEquals(2, takeOvers);
    }

    @Test
    void aBeatWithMongoDownKeepsTheLeadershipItHadWithoutThrowing() {
        LeadershipCommand leadership = beats(new ScriptedLeaderLease().leads(1).mongoDown().leads(1), 3);

        assertEquals(List.of("took 1"), lines);
        assertEquals(OptionalInt.of(1), leadership.leadingTerm());
    }

    private LeadershipCommand beats(ScriptedLeaderLease lease, int count) {
        LeadershipCommand leadership = new LeadershipCommand(lease, new RecordingLeaderLog(), () -> takeOvers++);
        IntStream.range(0, count).forEach(beat -> leadership.execute());
        return leadership;
    }

    private final class RecordingLeaderLog extends LeaderLog {

        RecordingLeaderLog() {
            super(new WorkerIdentity("control-n1", "n1"));
        }

        @Override
        public void tookLeadership(long term) {
            lines.add("took " + term);
        }

        @Override
        public void lostLeadership(long term) {
            lines.add("lost " + term);
        }
    }
}
