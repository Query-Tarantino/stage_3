package org.ulpgc.tarantino.bench.trace;

import org.ulpgc.tarantino.bench.health.HealthCsvWriter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.stream.Stream;

/**
 * The Consul state of each {@code tarantino-query} instance that {@code bench health} wrote in {@code health.csv}
 * (SPEC §9), as {@link HealthObservation}s on the operator machine's clock. A poll Consul answered with no instance,
 * and a poll it did not answer, have no instance and give no observation.
 */
final class HealthCsvReader {

    private static final String FIELD_SEPARATOR = ",";
    private static final int INSTANT = 0;
    private static final int WORKER_ID = 1;
    private static final int STATE = 2;

    private HealthCsvReader() {
    }

    /** Every observation of the run's {@code health.csv}, none when the run has no such file. */
    static List<HealthObservation> read(Path runDirectory) throws IOException {
        Path file = runDirectory.resolve(HealthCsvWriter.FILE_NAME);
        if (!Files.isRegularFile(file)) {
            return List.of();
        }
        try (Stream<String> lines = Files.lines(file)) {
            return lines.filter(line -> !line.isBlank() && !line.equals(HealthCsvWriter.HEADER))
                    .map(line -> line.split(FIELD_SEPARATOR, -1))
                    .filter(HealthCsvReader::namesAnInstance)
                    .map(HealthCsvReader::observation)
                    .toList();
        }
    }

    private static boolean namesAnInstance(String[] fields) {
        return fields.length > STATE && !fields[WORKER_ID].isBlank() && !fields[STATE].isBlank();
    }

    private static HealthObservation observation(String[] fields) {
        return new HealthObservation(Instant.parse(fields[INSTANT]), Optional.of(fields[WORKER_ID]), Optional.empty(),
                OptionalInt.empty(), state(fields[STATE]));
    }

    private static HealthObservation.State state(String state) {
        try {
            return HealthObservation.State.valueOf(state.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknownState) {
            return HealthObservation.State.UNKNOWN;
        }
    }
}
