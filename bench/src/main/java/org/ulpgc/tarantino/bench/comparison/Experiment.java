package org.ulpgc.tarantino.bench.comparison;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The experiments of block {@code comparison} (SPEC §9), with what their trial names leave implicit: {@code grid-backups}
 * runs design {@code grid} and {@code doc-replicas} design {@code local}, every variant runs at {@code W4}, and each
 * variant changes one factor against the {@code W4} trials of {@code design-comparison}. {@code local-comparison} is
 * the benchmark on one computer (SPEC §9): its configurations {@code P1} to {@code P4} are one to four worker processes
 * on the same host, so all its scaling is of processes, against {@code P1}.
 */
enum Experiment {

    DESIGN_COMPARISON("design-comparison", null, null),
    GRID_BACKUPS("grid-backups", Experiment.GRID, "backups"),
    INDEX_BATCH("index-batch", null, "batch"),
    DOC_REPLICAS("doc-replicas", Experiment.LOCAL, "replicas"),
    LOCAL_COMPARISON("local-comparison", null, null);

    static final String BASELINE = "W1";
    static final String BASE_CONFIGURATION = "W4";
    static final String PROCESS_SCALING = "W2P4";
    static final String LOCAL_BASELINE = "P1";
    static final List<String> CONFIGURATIONS = List.of(BASELINE, "W2", "W3", BASE_CONFIGURATION, PROCESS_SCALING,
            LOCAL_BASELINE, "P2", "P3", "P4");
    static final String GRID = "grid";
    static final String LOCAL = "local";

    private static final Pattern RUN_ID = Pattern.compile("\\d{8}-\\d{6}-(.+)-[0-9a-f]{7,40}");

    private final String name;
    private final String design;
    private final String variantFactor;

    Experiment(String name, String design, String variantFactor) {
        this.name = name;
        this.design = design;
        this.variantFactor = variantFactor;
    }

    /** The experiment of a run, from its {@code run_id}, {@code <YYYYMMDD-HHMMSS>-<experiment>-<short commit>}. */
    static Experiment ofRun(String runId) {
        Matcher matcher = RUN_ID.matcher(runId);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("Not a run_id: " + runId);
        }
        return Arrays.stream(values())
                .filter(experiment -> experiment.name.equals(matcher.group(1)))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Run " + runId + " is not of block comparison"));
    }

    String experimentName() {
        return name;
    }

    Optional<String> design() {
        return Optional.ofNullable(design);
    }

    Optional<String> variantFactor() {
        return Optional.ofNullable(variantFactor);
    }

    boolean isVariant() {
        return variantFactor != null;
    }

    /** The configuration every other one of this experiment scales against: {@code W1}, or {@code P1} on one computer. */
    String baseline() {
        return this == LOCAL_COMPARISON ? LOCAL_BASELINE : BASELINE;
    }

    /** Whether going from the baseline to {@code configuration} adds processes on the same computers, not computers. */
    boolean scalesProcesses(String configuration) {
        return this == LOCAL_COMPARISON || PROCESS_SCALING.equals(configuration);
    }
}
