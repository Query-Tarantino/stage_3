package org.ulpgc.tarantino.devops.integrationtest.model.recovery;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The queue-take experiment of one take: rows 05 and 06 of SPEC §8.2, five times each, in design {@code local}, with the
 * hypotheses it declared before any run (SPEC §4.2, "Lost messages").
 */
public record QueueTakePlan(String take) {

    public static final int RUNS_PER_ROW = 5;
    public static final String DESIGN = "local";
    public static final List<String> ROWS = List.of("05", "06");
    private static final String STAGE_2_RUN = "20261106-073911-recovery-delay-c1376c7";
    private static final List<String> SHARED = List.of(
            "Timing: scripts/recovery/recovery.env, TARANTINO_REQUEUE_SECONDS=10 and TARANTINO_RECONCILE_SECONDS=3, and TARANTINO_HAZELCAST_FAILURE_SECONDS at its default, 10",
            "Stage 2: run " + STAGE_2_RUN + ", whose rows 04 and 05 are rows 05 and 06 here. Over every book claimed after the crash, the median reclaim_delay was 3.8 and 5.0 s with activemq-persistent, which requeued nothing, and 11.5 and 5.6 s with hazelcast, whose requeued books had a median requeue_delay of 11.8 and 11.7 s",
            "What the crash holds: in row 05 the messages the dead worker's download threads had taken, in row 06 those of its open batch, at most TARANTINO_INDEX_BATCH=5");
    private static final Map<String, List<String>> HYPOTHESES = Map.of(
            "transactional", List.of(
                    "H1: counted per run, as the runs where control requeues none of the books the crash left behind. Hazelcast rolls back the dead member's takes when it removes the member, which gave the messages back in 0.3 to 3 s in 11 of 16 two-member probes of the F3 common PR, one take each. Row 06 holds one take, the open batch, so at least 3 of its 5 runs; row 05 holds one take per busy download thread, up to TARANTINO_PARALLEL_DOWNLOADS=8, and every one must come back, so fewer, possibly none",
                    "H2: in the other runs control requeues the messages the dead worker held, with requeue_delay 17 to 26 s as with plain, because Hazelcast 5.7 sends that rollback without waiting for it and in 5 of those 16 probes never gave the messages back",
                    "H3: in row 06 the median reclaim_delay is under 5 s, as Stage 2's activemq-persistent; in row 05 only if most of its runs fall under H1, and otherwise near plain's. The p95 of both rows is that of plain, set by the runs of H2",
                    "H4: bench recovery passes in every run: a message that comes back after control requeued its book is dropped by the claim, so no book is claimed twice"),
            "plain", List.of(
                    "H1: control requeues books in every run, with requeue_delay 17 to 26 s: the first pass after TARANTINO_REQUEUE_SECONDS from the book's enqueued_at finds it missing, and the leader requeues it on the first pass at least TARANTINO_REQUEUE_SECONDS after that one (SPEC 5.3 step 4), so twice 10 s plus up to two reconciliations of 3 s, less the up to 3 s between its enqueued_at and the crash",
                    "H2: for the requeued books, reclaim_delay minus requeue_delay has a median under 1.5 s",
                    "H3: for the books control requeued, the median reclaim_delay of each row is 7 to 16 s, about one TARANTINO_REQUEUE_SECONDS, above Stage 2's hazelcast, which took its messages the same way but requeued after one TARANTINO_REQUEUE_SECONDS instead of two; the books it did not requeue stay within 2 s of Stage 2's",
                    "H4: bench recovery passes in every run"));

    public QueueTakePlan {
        if (!RecoverySettings.TAKES.contains(take)) {
            throw new IllegalArgumentException("No take " + take);
        }
    }

    /** The runs in their order: every row once per repetition. */
    public List<RecoveryRow> runs() {
        List<RecoveryRow> runs = new ArrayList<>();
        for (int repetition = 1; repetition <= RUNS_PER_ROW; repetition++) {
            ROWS.forEach(row -> runs.add(RecoveryRow.named(row).orElseThrow()));
        }
        return runs;
    }

    public RecoverySettings settings() {
        return new RecoverySettings(DESIGN, take);
    }

    /** What the experiment prints before running, and all it prints with {@code --dry-run}. */
    public List<String> lines() {
        List<String> lines = new ArrayList<>(SHARED);
        lines.addAll(HYPOTHESES.get(take));
        lines.add("Stack: docker-compose.dev.yml, design local, --scale worker=3 --scale control=2, scripts/recovery/recovery.env and TARANTINO_QUEUE_TAKE=" + take + ", from a clean commit of dev");
        List<RecoveryRow> runs = runs();
        for (int run = 0; run < runs.size(); run++) {
            RecoveryRow row = runs.get(run);
            lines.add("Run " + (run + 1) + ": integration-test.recovery " + row.id() + " " + DESIGN + " " + take + ", row " + row.number()
                    + " of SPEC 8.2, repetition " + (run / ROWS.size() + 1));
        }
        lines.add("Then: integration-test.recovery-delay over these " + runs.size() + " runs and those of the other take, into recovery-delay.csv, with the median requeue_delay and reclaim_delay per row and take");
        return lines;
    }
}
