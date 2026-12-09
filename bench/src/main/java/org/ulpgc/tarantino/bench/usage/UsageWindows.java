package org.ulpgc.tarantino.bench.usage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.availability.Period;
import org.ulpgc.tarantino.bench.coordination.TransitionLogs;
import org.ulpgc.tarantino.bench.fault.FaultLoadFile;
import org.ulpgc.tarantino.bench.fault.FaultRun;
import org.ulpgc.tarantino.bench.fault.LoadRequest;
import org.ulpgc.tarantino.bench.resources.PhaseWindow;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

/**
 * The windows {@code bench usage} reports (SPEC §9). In a trial: ingestion and indexing as one window, from the first
 * download claim to the last batch published, read from its transition lines, which carry the clock of the node that
 * wrote each; and each search phase, from the first to the last request of its {@code load/<trial>-clients-<n>.csv.gz},
 * on the operator machine's clock, like the samples. In a fault run: the periods before, during and after the fault,
 * by the {@code scheduled_at} of its load and the {@code failed_at} and {@code restored_at} of its {@code fault.json}
 * (SPEC §8.4), all on the operator machine's clock.
 */
final class UsageWindows {

    static final String PIPELINE = "phase=ingestion-indexing";

    private static final Logger LOGGER = LoggerFactory.getLogger(UsageWindows.class);
    private static final String LOAD_FOLDER = "load";
    private static final Pattern PHASE_FILE = Pattern.compile("(.+)-clients-([1-9]\\d*)\\.csv\\.gz");
    private static final String CLIENTS = "clients=";
    private static final String PERIOD = "period=";
    private static final String SEPARATOR = ",";
    private static final String INSTANT_COLUMN = "instant";

    private UsageWindows() {
    }

    static List<UsageWindow> ofTrial(Path runDirectory, String trial) {
        return Stream.concat(pipeline(runDirectory.resolve(TransitionLogs.FOLDER).resolve(trial)).stream(),
                searchPhases(runDirectory.resolve(LOAD_FOLDER), trial).stream()).toList();
    }

    static List<UsageWindow> ofFault(Path runDirectory, FaultRun fault) {
        List<Instant> planned = FaultLoadFile.read(runDirectory).stream().map(LoadRequest::scheduledAt).sorted().toList();
        if (planned.isEmpty()) {
            return List.of();
        }
        return List.of(new UsageWindow(PERIOD + Period.BEFORE.value(), planned.getFirst(), fault.failedAt()),
                new UsageWindow(PERIOD + Period.DURING.value(), fault.failedAt(), fault.restoredAt()),
                new UsageWindow(PERIOD + Period.AFTER.value(), fault.restoredAt(), planned.getLast()));
    }

    private static Optional<UsageWindow> pipeline(Path trialLogs) {
        if (!Files.isDirectory(trialLogs)) {
            LOGGER.warn("{} does not exist: no ingestion and indexing window", trialLogs);
            return Optional.empty();
        }
        List<PhaseWindow> phases = PhaseWindow.of(TransitionLogs.under(trialLogs));
        return phases.stream().map(PhaseWindow::start).min(Comparator.naturalOrder())
                .flatMap(start -> phases.stream().map(PhaseWindow::end).max(Comparator.naturalOrder())
                        .map(end -> new UsageWindow(PIPELINE, start, end)));
    }

    private static List<UsageWindow> searchPhases(Path loadFolder, String trial) {
        if (!Files.isDirectory(loadFolder)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(loadFolder)) {
            return files.map(file -> searchPhase(file, trial)).flatMap(Optional::stream)
                    .sorted(Comparator.comparing(UsageWindow::start)).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Optional<UsageWindow> searchPhase(Path file, String trial) {
        Matcher name = PHASE_FILE.matcher(file.getFileName().toString());
        if (!name.matches() || !name.group(1).equals(trial)) {
            return Optional.empty();
        }
        try {
            return sendWindow(file, CLIENTS + name.group(2));
        } catch (RuntimeException e) {
            LOGGER.warn("Skipped {}, which cannot be read whole: {}", file, e.getMessage());
            return Optional.empty();
        }
    }

    private static Optional<UsageWindow> sendWindow(Path loadFile, String label) {
        try (BufferedReader rows = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(loadFile)), StandardCharsets.UTF_8))) {
            String header = rows.readLine();
            if (header == null || !header.startsWith(INSTANT_COLUMN + SEPARATOR)) {
                throw new IllegalStateException(loadFile + " does not start with the column " + INSTANT_COLUMN);
            }
            return rows.lines().filter(row -> !row.isBlank())
                    .map(row -> Instant.parse(row.substring(0, row.indexOf(SEPARATOR))))
                    .collect(Collectors.teeing(Collectors.minBy(Comparator.<Instant>naturalOrder()),
                            Collectors.maxBy(Comparator.<Instant>naturalOrder()),
                            (first, last) -> first.flatMap(start -> last.map(end -> new UsageWindow(label, start, end)))));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
