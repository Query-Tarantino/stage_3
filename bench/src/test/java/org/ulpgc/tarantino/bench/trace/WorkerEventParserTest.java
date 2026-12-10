package org.ulpgc.tarantino.bench.trace;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkerEventParserTest {

    private final WorkerEventParser parser = new WorkerEventParser();

    @Test
    void parsesAllFourRoleLifecycleTransitions() {
        List<String> lines = List.of(
                "role name=query from=STOPPED to=STARTING assignment=1 at=2026-11-21T10:07:09.100Z worker=n4-w1 node=n4",
                "role name=query from=STARTING to=ACTIVE assignment=1 at=2026-11-21T10:07:10.004Z worker=n4-w1 node=n4",
                "role name=query from=ACTIVE to=STOPPING assignment=2 at=2026-11-21T10:08:00.250Z worker=n2-w1 node=n2",
                "role name=query from=STOPPING to=STOPPED assignment=2 at=2026-11-21T10:08:00.900Z worker=n2-w1 node=n2"
        );

        RoleEvent starting = assertInstanceOf(WorkerEventParser.RoleOutcome.class, parser.parseLine(lines.get(0))).event();
        assertEquals("query", starting.role());
        assertEquals(RoleEvent.State.STOPPED, starting.from());
        assertEquals(RoleEvent.State.STARTING, starting.to());
        assertEquals(1L, starting.assignment());
        assertEquals(Instant.parse("2026-11-21T10:07:09.100Z"), starting.at());
        assertEquals("n4-w1", starting.worker());
        assertEquals("n4", starting.node());

        RoleEvent active = assertInstanceOf(WorkerEventParser.RoleOutcome.class, parser.parseLine(lines.get(1))).event();
        assertEquals(RoleEvent.State.STARTING, active.from());
        assertEquals(RoleEvent.State.ACTIVE, active.to());
        assertEquals("n4-w1", active.worker());
        assertEquals("n4", active.node());

        RoleEvent stopping = assertInstanceOf(WorkerEventParser.RoleOutcome.class, parser.parseLine(lines.get(2))).event();
        assertEquals(RoleEvent.State.ACTIVE, stopping.from());
        assertEquals(RoleEvent.State.STOPPING, stopping.to());
        assertEquals(2L, stopping.assignment());
        assertEquals("n2-w1", stopping.worker());
        assertEquals("n2", stopping.node());

        RoleEvent stopped = assertInstanceOf(WorkerEventParser.RoleOutcome.class, parser.parseLine(lines.get(3))).event();
        assertEquals(RoleEvent.State.STOPPING, stopped.from());
        assertEquals(RoleEvent.State.STOPPED, stopped.to());
        assertEquals(Instant.parse("2026-11-21T10:08:00.900Z"), stopped.at());
    }

    @Test
    void parsesMigrationEventAndComputesExactWindow() {
        String line = "migration event=finished planned=90 completed=90 took_ms=1840 at=2026-11-21T10:11:02.700Z worker=n1-w1 node=n1";

        MigrationEvent event = assertInstanceOf(
                WorkerEventParser.MigrationOutcome.class, parser.parseLine(line)).event();

        assertEquals("finished", event.event());
        assertEquals(90, event.planned());
        assertEquals(90, event.completed());
        assertEquals(1840L, event.tookMillis());
        assertEquals(Duration.ofMillis(1840L), event.duration());
        assertEquals(Instant.parse("2026-11-21T10:11:02.700Z"), event.finishedAt());
        assertEquals(Instant.parse("2026-11-21T10:11:00.860Z"), event.startedAt());
        assertEquals("n1-w1", event.worker());
        assertEquals("n1", event.node());

        assertTrue(event.contains(Instant.parse("2026-11-21T10:11:00.860Z")));
        assertTrue(event.contains(Instant.parse("2026-11-21T10:11:01.500Z")));
        assertTrue(event.contains(Instant.parse("2026-11-21T10:11:02.700Z")));
        assertFalse(event.contains(Instant.parse("2026-11-21T10:11:00.859Z")));
        assertFalse(event.contains(Instant.parse("2026-11-21T10:11:02.701Z")));
    }

    @Test
    void supportsDockerAndSlf4jPrefixesAndIgnoresIrrelevantLines() {
        String dockerRole = "worker-n4-1  | 2026-11-21T10:07:10.005123456Z [assignment-1] INFO org.ulpgc.tarantino.common.operations.RoleLog - role name=query from=STARTING to=ACTIVE assignment=3 at=2026-11-21T10:07:10.004Z worker=n4-w1 node=n4";
        String dockerMigration = "worker-n1-1  | 2026-11-21T10:11:02.701000000Z [hz.event-1] INFO org.ulpgc.tarantino.common.operations.GridLog - migration event=finished planned=45 completed=45 took_ms=500 at=2026-11-21T10:11:02.700Z worker=n1-w1 node=n1";

        RoleEvent role = assertInstanceOf(WorkerEventParser.RoleOutcome.class, parser.parseLine(dockerRole)).event();
        assertEquals("n4-w1", role.worker());
        assertEquals("n4", role.node());
        assertEquals(3L, role.assignment());

        MigrationEvent migration = assertInstanceOf(
                WorkerEventParser.MigrationOutcome.class, parser.parseLine(dockerMigration)).event();
        assertEquals(Instant.parse("2026-11-21T10:11:02.200Z"), migration.startedAt());
        assertEquals("n1-w1", migration.worker());
        assertEquals("n1", migration.node());

        assertInstanceOf(WorkerEventParser.IgnoredOutcome.class,
                parser.parseLine("2026-11-21T10:07:09.000Z INFO Worker started with role manager and migration listener"));
        assertInstanceOf(WorkerEventParser.IgnoredOutcome.class,
                parser.parseLine("snapshot batch_id=b1 generation=1 index_version=g1-b1-abc load_ms=12 at=2026-11-21T10:07:09Z worker=n4-w1 node=n4"));
        assertInstanceOf(WorkerEventParser.IgnoredOutcome.class, parser.parseLine("   "));
    }

    @Test
    void rejectsMissingRequiredFieldsInvalidNumbersAndInvalidTimestampsAsMalformed() {
        String missingField = "role name=query from=STARTING assignment=1 at=2026-11-21T10:07:10Z worker=n4-w1 node=n4";
        String invalidNumberRole = "role name=query from=STARTING to=ACTIVE assignment=abc at=2026-11-21T10:07:10Z worker=n4-w1 node=n4";
        String invalidNumberMigration = "migration event=finished planned=90 completed=90 took_ms=notanumber at=2026-11-21T10:11:02.700Z worker=n1-w1 node=n1";
        String negativeTookMs = "migration event=finished planned=90 completed=90 took_ms=-5 at=2026-11-21T10:11:02.700Z worker=n1-w1 node=n1";
        String invalidTimestampRole = "role name=query from=STARTING to=ACTIVE assignment=1 at=2026-13-99T10:07:10Z worker=n4-w1 node=n4";
        String invalidTimestampMigration = "migration event=finished planned=10 completed=10 took_ms=100 at=bad-time worker=n1-w1 node=n1";
        String unknownRoleState = "role name=query from=STARTING to=READY assignment=1 at=2026-11-21T10:07:10Z worker=n4-w1 node=n4";

        WorkerEventParser.MalformedOutcome m1 = assertInstanceOf(
                WorkerEventParser.MalformedOutcome.class, parser.parseLine(missingField));
        assertEquals("role", m1.record().kind());
        assertTrue(m1.record().reason().contains("to"));

        WorkerEventParser.MalformedOutcome m2 = assertInstanceOf(
                WorkerEventParser.MalformedOutcome.class, parser.parseLine(invalidNumberRole));
        assertEquals("role", m2.record().kind());

        WorkerEventParser.MalformedOutcome m3 = assertInstanceOf(
                WorkerEventParser.MalformedOutcome.class, parser.parseLine(invalidNumberMigration));
        assertEquals("migration", m3.record().kind());

        WorkerEventParser.MalformedOutcome m4 = assertInstanceOf(
                WorkerEventParser.MalformedOutcome.class, parser.parseLine(negativeTookMs));
        assertEquals("migration", m4.record().kind());

        WorkerEventParser.MalformedOutcome m5 = assertInstanceOf(
                WorkerEventParser.MalformedOutcome.class, parser.parseLine(invalidTimestampRole));
        assertEquals("role", m5.record().kind());

        WorkerEventParser.MalformedOutcome m6 = assertInstanceOf(
                WorkerEventParser.MalformedOutcome.class, parser.parseLine(invalidTimestampMigration));
        assertEquals("migration", m6.record().kind());

        WorkerEventParser.MalformedOutcome m7 = assertInstanceOf(
                WorkerEventParser.MalformedOutcome.class, parser.parseLine(unknownRoleState));
        assertEquals("role", m7.record().kind());
    }

    @Test
    void streamsPlainAndGzipWorkerLogsWithoutAbortingOnInvalidLines(@TempDir Path tempDir) throws IOException {
        Path gzLog = tempDir.resolve("worker.log.gz");
        List<String> lines = List.of(
                "2026-11-21T10:07:09.000Z INFO Booting worker",
                "worker-1 | 2026-11-21T10:07:10.004Z INFO RoleLog - role name=query from=STARTING to=ACTIVE assignment=1 at=2026-11-21T10:07:10.004Z worker=n4-w1 node=n4",
                "worker-1 | 2026-11-21T10:11:02.700Z INFO GridLog - migration event=finished planned=12 completed=12 took_ms=320 at=2026-11-21T10:11:02.700Z worker=n1-w1 node=n1",
                "worker-1 | migration event=finished planned=12 completed=12 took_ms=bad at=2026-11-21T10:11:03.000Z worker=n1-w1 node=n1"
        );
        try (GZIPOutputStream gzip = new GZIPOutputStream(Files.newOutputStream(gzLog));
             Writer writer = new OutputStreamWriter(gzip, StandardCharsets.UTF_8)) {
            for (String line : lines) {
                writer.write(line);
                writer.write('\n');
            }
        }

        WorkerEventParser.ParseResult result = parser.parseFile(gzLog);
        assertEquals(4L, result.summary().totalLines());
        assertEquals(1L, result.summary().roleCount());
        assertEquals(1L, result.summary().migrationCount());
        assertEquals(1L, result.summary().ignoredCount());
        assertEquals(1L, result.summary().malformedCount());
        assertEquals(1, result.roleEvents().size());
        assertEquals(1, result.migrationEvents().size());
        assertEquals(1, result.malformedRecords().size());
        assertEquals(4L, result.malformedRecords().getFirst().lineNumber());
    }
}
