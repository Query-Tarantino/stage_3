package org.ulpgc.tarantino.bench.trace;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Explicit, non-recursive file-layout resolver for Stage 3 benchmark run directories (SPEC §9).
 *
 * <p>Supports both run-level layouts (no {@code <trial>} subdirectory, such as {@code routing-trace} and
 * {@code node-loss}) and trial-scoped layouts (with an explicit {@code <trial>} segment):</p>
 * <ul>
 *   <li>Worker/process logs: {@code logs/<node>/<process>.log(.gz)} or {@code logs/<trial>/<node>/<process>.log(.gz)}</li>
 *   <li>Gateway logs: {@code gateway/<node>.log(.gz)} or {@code gateway/<trial>/<node>.log(.gz)}</li>
 *   <li>Load CSVs: {@code load/fault-load.csv(.gz)} or {@code load/<trial>-<phase>.csv(.gz)}</li>
 *   <li>Manifest: {@code manifest.json}</li>
 *   <li>Routing-trace cases: {@code trace-cases.json}</li>
 * </ul>
 *
 * <p>Never performs recursive directory walks and rejects ambiguous duplicates when both plain and {@code .gz} variants
 * exist for the same logical file.</p>
 */
public final class TraceRunLayout {

    public static final String LOGS_DIR = "logs";
    public static final String GATEWAY_DIR = "gateway";
    public static final String LOAD_DIR = "load";
    public static final String MANIFEST_FILE = "manifest.json";
    public static final String TRACE_CASES_FILE = TraceCasesReader.FILE_NAME;
    public static final String FAULT_LOAD_STEM = "fault-load";

    private static final String LOG_SUFFIX = ".log";
    private static final String LOG_GZ_SUFFIX = ".log.gz";
    private static final String CSV_SUFFIX = ".csv";
    private static final String CSV_GZ_SUFFIX = ".csv.gz";

    private final Path runDirectory;
    private final Optional<String> trial;

    private TraceRunLayout(Path runDirectory, Optional<String> trial) {
        this.runDirectory = Objects.requireNonNull(runDirectory, "runDirectory must not be null");
        this.trial = Objects.requireNonNull(trial, "trial must not be null");
    }

    /** Resolved worker/process log file paired with its node and process names. */
    public record WorkerLogFile(String node, String process, Path path) {

        public static final Comparator<WorkerLogFile> ORDER = Comparator
                .comparing(WorkerLogFile::node)
                .thenComparing(WorkerLogFile::process);

        public WorkerLogFile {
            Objects.requireNonNull(node, "node must not be null");
            Objects.requireNonNull(process, "process must not be null");
            Objects.requireNonNull(path, "path must not be null");
            if (node.isBlank()) {
                throw new IllegalArgumentException("node must not be blank");
            }
            if (process.isBlank()) {
                throw new IllegalArgumentException("process must not be blank");
            }
        }
    }

    /** Resolved gateway log file paired with its gateway node name. */
    public record GatewayLogFile(String node, Path path) {

        public static final Comparator<GatewayLogFile> ORDER = Comparator.comparing(GatewayLogFile::node);

        public GatewayLogFile {
            Objects.requireNonNull(node, "node must not be null");
            Objects.requireNonNull(path, "path must not be null");
            if (node.isBlank()) {
                throw new IllegalArgumentException("node must not be blank");
            }
        }
    }

    /** Creates a layout resolver for a run without {@code <trial>} subdirectories (e.g. {@code routing-trace}). */
    public static TraceRunLayout forRun(Path runDirectory) {
        return new TraceRunLayout(runDirectory, Optional.empty());
    }

    /** Creates a layout resolver scoped to an explicit {@code <trial>} directory segment. */
    public static TraceRunLayout forTrial(Path runDirectory, String trial) {
        return new TraceRunLayout(runDirectory, Optional.of(validateSegment(trial, "trial")));
    }

    /** Root directory of the run. */
    public Path runDirectory() {
        return runDirectory;
    }

    /** Optional trial segment when this layout is trial-scoped. */
    public Optional<String> trial() {
        return trial;
    }

    /** Path to {@code manifest.json} at the root of the run directory. */
    public Path manifestFile() {
        return runDirectory.resolve(MANIFEST_FILE);
    }

    /** Path to {@code trace-cases.json} at the root of the run directory. */
    public Path traceCasesFile() {
        return runDirectory.resolve(TRACE_CASES_FILE);
    }

    /** Directory holding {@code <node>/<process>.log} entries for this layout. */
    public Path logsDirectory() {
        Path base = runDirectory.resolve(LOGS_DIR);
        return trial.map(base::resolve).orElse(base);
    }

    /** Directory holding {@code <node>.log(.gz)} gateway logs for this layout. */
    public Path gatewayDirectory() {
        Path base = runDirectory.resolve(GATEWAY_DIR);
        return trial.map(base::resolve).orElse(base);
    }

    /** Directory holding load generator CSV files ({@code load/}). */
    public Path loadDirectory() {
        return runDirectory.resolve(LOAD_DIR);
    }

    /**
     * Resolves all {@code <node>/<process>.log} and {@code .log.gz} files strictly two levels below
     * {@link #logsDirectory()}, ordered deterministically by {@code (node, process)}.
     */
    public List<WorkerLogFile> workerLogs() throws IOException {
        Path base = logsDirectory();
        if (!Files.exists(base)) {
            return List.of();
        }
        if (!Files.isDirectory(base)) {
            throw new IllegalArgumentException("Expected logs directory, found non-directory: " + base);
        }

        Map<String, WorkerLogFile> byKey = new LinkedHashMap<>();
        List<Path> nodeDirs;
        try (Stream<Path> entries = Files.list(base)) {
            nodeDirs = entries.filter(Files::isDirectory)
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .toList();
        }

        for (Path nodeDir : nodeDirs) {
            String node = nodeDir.getFileName().toString();
            List<Path> files;
            try (Stream<Path> entries = Files.list(nodeDir)) {
                files = entries.filter(Files::isRegularFile)
                        .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                        .toList();
            }
            for (Path file : files) {
                Optional<String> process = stripLogSuffix(file.getFileName().toString());
                if (process.isEmpty()) {
                    continue;
                }
                String key = node + "/" + process.get();
                WorkerLogFile existing = byKey.putIfAbsent(key, new WorkerLogFile(node, process.get(), file));
                if (existing != null) {
                    throw new IllegalStateException(
                            "Ambiguous duplicate worker log for " + key + ": " + existing.path() + " and " + file);
                }
            }
        }

        return byKey.values().stream().sorted(WorkerLogFile.ORDER).toList();
    }

    /**
     * Resolves all {@code <node>.log.gz} and {@code <node>.log} files strictly one level below
     * {@link #gatewayDirectory()}, ordered deterministically by {@code node}.
     */
    public List<GatewayLogFile> gatewayLogs() throws IOException {
        Path base = gatewayDirectory();
        if (!Files.exists(base)) {
            return List.of();
        }
        if (!Files.isDirectory(base)) {
            throw new IllegalArgumentException("Expected gateway directory, found non-directory: " + base);
        }

        Map<String, GatewayLogFile> byNode = new LinkedHashMap<>();
        List<Path> files;
        try (Stream<Path> entries = Files.list(base)) {
            files = entries.filter(Files::isRegularFile)
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .toList();
        }

        for (Path file : files) {
            Optional<String> node = stripLogSuffix(file.getFileName().toString());
            if (node.isEmpty()) {
                continue;
            }
            GatewayLogFile existing = byNode.putIfAbsent(node.get(), new GatewayLogFile(node.get(), file));
            if (existing != null) {
                throw new IllegalStateException(
                        "Ambiguous duplicate gateway log for node '" + node.get() + "': "
                                + existing.path() + " and " + file);
            }
        }

        return byNode.values().stream().sorted(GatewayLogFile.ORDER).toList();
    }

    /**
     * Resolves {@code load/fault-load.csv.gz} or {@code load/fault-load.csv} (SPEC §9), rejecting ambiguity when both
     * exist.
     */
    public Optional<Path> faultLoadCsv() {
        return resolveUniqueCsv(FAULT_LOAD_STEM);
    }

    /**
     * Resolves {@code load/<trial>-<phase>.csv.gz} or {@code load/<trial>-<phase>.csv} (SPEC §9) for a trial-scoped
     * layout, rejecting ambiguity when both exist.
     */
    public Optional<Path> trialLoadCsv(String phase) {
        if (trial.isEmpty()) {
            throw new IllegalStateException("trialLoadCsv requires a trial-scoped TraceRunLayout");
        }
        String validPhase = validateSegment(phase, "phase");
        return resolveUniqueCsv(trial.get() + "-" + validPhase);
    }

    private Optional<Path> resolveUniqueCsv(String stem) {
        Path dir = loadDirectory();
        if (!Files.exists(dir)) {
            return Optional.empty();
        }
        if (!Files.isDirectory(dir)) {
            throw new IllegalArgumentException("Expected load directory, found non-directory: " + dir);
        }
        Path compressed = dir.resolve(stem + CSV_GZ_SUFFIX);
        Path plain = dir.resolve(stem + CSV_SUFFIX);
        boolean hasCompressed = Files.isRegularFile(compressed);
        boolean hasPlain = Files.isRegularFile(plain);
        if (hasCompressed && hasPlain) {
            throw new IllegalStateException(
                    "Ambiguous duplicate load CSV for '" + stem + "': " + plain + " and " + compressed);
        }
        if (hasCompressed) {
            return Optional.of(compressed);
        }
        if (hasPlain) {
            return Optional.of(plain);
        }
        return Optional.empty();
    }

    private static Optional<String> stripLogSuffix(String fileName) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        String stem;
        if (lower.endsWith(LOG_GZ_SUFFIX)) {
            stem = fileName.substring(0, fileName.length() - LOG_GZ_SUFFIX.length());
        } else if (lower.endsWith(LOG_SUFFIX)) {
            stem = fileName.substring(0, fileName.length() - LOG_SUFFIX.length());
        } else {
            return Optional.empty();
        }
        return stem.isBlank() ? Optional.empty() : Optional.of(stem);
    }

    private static String validateSegment(String raw, String name) {
        Objects.requireNonNull(raw, name + " must not be null");
        String trimmed = raw.strip();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        if (trimmed.equals(".") || trimmed.equals("..")
                || trimmed.contains("/") || trimmed.contains("\\")) {
            throw new IllegalArgumentException(name + " must be a single path segment: '" + raw + "'");
        }
        return trimmed;
    }
}
