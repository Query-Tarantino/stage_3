package org.ulpgc.tarantino.bench.usage;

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
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

/**
 * The windows {@code bench usage} reports (SPEC §9): in a trial, ingestion and indexing together, from its transition
 * lines, and each search phase, from the first to the last request of its {@code load/<trial>-clients-<n>.csv.gz}; in
 * a fault run, the periods before, during and after the fault, by the {@code scheduled_at} of its load and the
 * {@code failed_at} and {@code restored_at} of its {@code fault.json} (SPEC §8.4). Transition lines carry the clock of
 * their node; the lab's offsets are a few milliseconds, well under the one-second samples they slice.
 */
final class UsageWindows {

    static final String PIPELINE = "ingestion-indexing";
    static final String BEFORE = "before";
    static final String DURING = "during";
    static final String AFTER = "after";

    private static final String LOAD_FOLDER = "load";
    private static final Pattern PHASE_FILE = Pattern.compile("(.+)-(clients-[1-9]\\d*)\\.csv\\.gz");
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
        return List.of(new UsageWindow(BEFORE, planned.getFirst(), fault.failedAt()),
                new UsageWindow(DURING, fault.failedAt(), fault.restoredAt()),
                new UsageWindow(AFTER, fault.restoredAt(), planned.getLast()));
    }

    private static Optional<UsageWindow> pipeline(Path trialLogs) {
        if (!Files.isDirectory(trialLogs)) {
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
        List<Instant> sent = sendInstants(file);
        return sent.stream().min(Comparator.naturalOrder())
                .flatMap(first -> sent.stream().max(Comparator.naturalOrder())
                        .map(last -> new UsageWindow(name.group(2), first, last)));
    }

    private static List<Instant> sendInstants(Path loadFile) {
        try (BufferedReader rows = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(loadFile)), StandardCharsets.UTF_8))) {
            String header = rows.readLine();
            if (header == null || !header.startsWith(INSTANT_COLUMN + SEPARATOR)) {
                throw new IllegalStateException(loadFile + " does not start with the column " + INSTANT_COLUMN);
            }
            return rows.lines().filter(row -> !row.isBlank())
                    .map(row -> Instant.parse(row.substring(0, row.indexOf(SEPARATOR)))).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
