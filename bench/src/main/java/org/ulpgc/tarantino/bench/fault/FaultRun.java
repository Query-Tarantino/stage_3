package org.ulpgc.tarantino.bench.fault;

import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

/**
 * {@code fault.json} of a {@code node-loss} run (SPEC §9): the row of §8.3 the scenario ran and the three instants of
 * §8.4, each {@code null} until it is reached, on the operator machine's clock.
 */
public record FaultRun(String scenario, String design, String configuration, List<String> stoppedNodes, String failureKind,
                boolean withinTolerance, Instant failedAt, Instant restoredAt, Instant recoveredAt) {

    public static final String FILE_NAME = "fault.json";
    public static final String PROCESS = "process";

    static FaultRun started(String scenario, String design, String configuration, List<String> stoppedNodes,
                            String failureKind, boolean withinTolerance) {
        return new FaultRun(scenario, design, configuration, List.copyOf(stoppedNodes), failureKind, withinTolerance, null, null, null);
    }

    /** The configuration this run's figures go under in {@code summary.csv}, as {@code scenario=F1-one-node,design=grid}. */
    public String summaryConfiguration() {
        return "scenario=" + scenario + ",design=" + design;
    }

    /** The nodes the scenario stopped, and none when it killed one process of a node that keeps running (SPEC §8.5). */
    public int nodesLost() {
        return PROCESS.equals(failureKind) ? 0 : stoppedNodes.size();
    }

    public static FaultRun read(Path runDirectory) {
        try {
            return TarantinoJson.mapper().readValue(Files.readString(runDirectory.resolve(FILE_NAME)), FaultRun.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    void writeTo(Path runDirectory) {
        try {
            Files.writeString(runDirectory.resolve(FILE_NAME), TarantinoJson.mapper().writerWithDefaultPrettyPrinter().writeValueAsString(this));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    FaultRun failed(Instant at) {
        return new FaultRun(scenario, design, configuration, stoppedNodes, failureKind, withinTolerance, at, restoredAt, recoveredAt);
    }

    FaultRun restored(Instant at) {
        return new FaultRun(scenario, design, configuration, stoppedNodes, failureKind, withinTolerance, failedAt, at, recoveredAt);
    }

    FaultRun recovered(Instant at) {
        return new FaultRun(scenario, design, configuration, stoppedNodes, failureKind, withinTolerance, failedAt, restoredAt, at);
    }
}
