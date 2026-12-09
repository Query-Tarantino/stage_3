package org.ulpgc.tarantino.bench.load;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.stats.SummaryStats;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

/**
 * {@code bench search-latency <run directory> [trial]}: reads B1 compressed load files
 * ({@code load/<trial>-clients-<n>.csv.gz}) strictly by CSV header column name and appends the six Stage 3 search
 * metrics ({@code search_throughput}, {@code search_latency_mean}, {@code search_latency_p95},
 * {@code search_latency_max}, {@code search_errors}, {@code search_timeouts}) per client count to {@code summary.csv}
 * (SPEC §9).
 *
 * <p>Throughput is computed as successful HTTP {@code 200} requests divided by the observed measurement window span
 * (earliest to latest request instant in seconds), or {@code 0.0} when there are no successful requests or the window
 * span is zero. Latency metrics are converted from {@code latency_us} to milliseconds over HTTP {@code 200} answers
 * only and are omitted when a configuration has zero successful answers rather than fabricating zero latencies.
 * HTTP/connection errors and timeouts are counted separately in {@code search_errors} and {@code search_timeouts}.</p>
 */
public final class SearchLatencyTool {

    static final int DONE = 0;
    static final int FAILED = 1;
    static final int WRONG_USAGE = 2;

    static final String THROUGHPUT = "search_throughput";
    static final String LATENCY_MEAN = "search_latency_mean";
    static final String LATENCY_P95 = "search_latency_p95";
    static final String LATENCY_MAX = "search_latency_max";
    static final String ERRORS = "search_errors";
    static final String TIMEOUTS = "search_timeouts";

    private static final Logger LOGGER = LoggerFactory.getLogger(SearchLatencyTool.class);
    private static final String USAGE = "Usage: bench search-latency <run directory> [trial]";
    private static final String LOAD_FOLDER = "load";
    private static final String COLUMN_INSTANT = "instant";
    private static final String COLUMN_STATUS = "status";
    private static final String COLUMN_LATENCY_US = "latency_us";
    private static final String COLUMN_ERROR_KIND = "error_kind";
    private static final List<String> REQUIRED_COLUMNS = List.of(
            COLUMN_INSTANT, COLUMN_STATUS, COLUMN_LATENCY_US, COLUMN_ERROR_KIND);

    private static final String REQUESTS_PER_SECOND = "requests/s";
    private static final String MILLISECONDS = "ms";
    private static final String REQUESTS = "requests";
    private static final String ERROR_NONE = "none";
    private static final String ERROR_HTTP = "http_error";
    private static final String ERROR_CONNECTION = "connection_error";
    private static final String ERROR_TIMEOUT = "timeout";
    private static final int HTTP_OK = 200;
    private static final int MIN_HTTP_STATUS = 100;
    private static final int MAX_HTTP_STATUS = 599;
    private static final double MICROS_PER_MILLI = 1_000.0;
    private static final double NANOS_PER_SECOND = 1_000_000_000.0;
    private static final char UTF8_BOM = '\uFEFF';

    private static final String FACTOR_TOKEN = "[A-Za-z0-9]+-[A-Za-z0-9]+";
    private static final Pattern TRIAL_NAME_PATTERN = Pattern.compile(
            "(" + FACTOR_TOKEN + "(?:-" + FACTOR_TOKEN + ")*)-rep-([1-9]\\d*)");
    private static final Pattern LOAD_FILE_PATTERN = Pattern.compile(
            "((" + FACTOR_TOKEN + "(?:-" + FACTOR_TOKEN + ")*)-rep-([1-9]\\d*))-clients-([1-9]\\d*)\\.csv\\.gz");
    private static final Pattern FACTOR_PAIR_PATTERN = Pattern.compile("([A-Za-z0-9]+)-([A-Za-z0-9]+)(?:-|$)");
    private static final Pattern DIGITS = Pattern.compile("\\d+");

    private record PhaseFile(
            Path path,
            String trialName,
            String rawFactors,
            int repetition,
            int clients,
            String configuration) {

        static final Comparator<PhaseFile> ORDER = Comparator
                .comparing((PhaseFile file) -> sortTokens(file.rawFactors()), SearchLatencyTool::compareTokens)
                .thenComparingInt(PhaseFile::clients)
                .thenComparingInt(PhaseFile::repetition)
                .thenComparing(file -> file.path().getFileName().toString());
    }

    /** Per-trial summary extracted from one {@code load/<trial>-clients-<n>.csv.gz} file. */
    record TrialMetrics(
            List<Double> okLatenciesMillis,
            double throughputRequestsPerSecond,
            long errors,
            long timeouts) {

        boolean hasSuccessfulRequests() {
            return !okLatenciesMillis.isEmpty();
        }

        double maxLatencyMillis() {
            return okLatenciesMillis.stream().mapToDouble(Double::doubleValue).max().orElseThrow();
        }
    }

    private SearchLatencyTool() {
    }

    public static int run(List<String> args) {
        if (args == null || args.isEmpty() || args.size() > 2) {
            LOGGER.error(USAGE);
            return WRONG_USAGE;
        }
        Path runDirectory = Path.of(args.getFirst());
        Optional<String> trialFilter = args.size() == 2 ? Optional.of(args.get(1)) : Optional.empty();
        if (trialFilter.isPresent() && !TRIAL_NAME_PATTERN.matcher(trialFilter.get()).matches()) {
            LOGGER.error("Invalid trial name '{}': expected <factor>-<value>-...-rep-<n>", trialFilter.get());
            return WRONG_USAGE;
        }
        try {
            Map<String, List<TrialMetrics>> byConfiguration = readRun(runDirectory.resolve(LOAD_FOLDER), trialFilter);
            if (byConfiguration.isEmpty()) {
                LOGGER.error("{} has no matching load/<trial>-clients-<n>.csv.gz files", runDirectory);
                return FAILED;
            }
            Path summaryCsv = runDirectory.resolve(SummaryStats.FILE_NAME);
            for (Map.Entry<String, List<TrialMetrics>> entry : byConfiguration.entrySet()) {
                appendConfigurationRows(summaryCsv, entry.getKey(), entry.getValue());
            }
            LOGGER.info("Summarised B1 search metrics for {} client configuration(s) in {}",
                    byConfiguration.size(), summaryCsv);
            return DONE;
        } catch (IllegalArgumentException | IOException failure) {
            LOGGER.error("Failed to summarise B1 search metrics in {}: {}", runDirectory, failure.getMessage());
            return FAILED;
        }
    }

    private static Map<String, List<TrialMetrics>> readRun(Path loadDir, Optional<String> trialFilter)
            throws IOException {
        if (!Files.isDirectory(loadDir)) {
            return Map.of();
        }
        List<PhaseFile> files;
        try (Stream<Path> entries = Files.list(loadDir)) {
            files = entries
                    .filter(Files::isRegularFile)
                    .map(SearchLatencyTool::parsePhaseFile)
                    .flatMap(Optional::stream)
                    .filter(file -> trialFilter.map(filter -> filter.equals(file.trialName())).orElse(true))
                    .sorted(PhaseFile.ORDER)
                    .toList();
        }
        Map<String, List<TrialMetrics>> byConfiguration = new LinkedHashMap<>();
        for (PhaseFile file : files) {
            byConfiguration.computeIfAbsent(file.configuration(), key -> new ArrayList<>())
                    .add(readPhaseFile(file.path()));
        }
        return byConfiguration;
    }

    private static Optional<PhaseFile> parsePhaseFile(Path path) {
        String name = path.getFileName().toString();
        Matcher matcher = LOAD_FILE_PATTERN.matcher(name);
        if (!matcher.matches()) {
            return Optional.empty();
        }
        String trialName = matcher.group(1);
        String rawFactors = matcher.group(2);
        int repetition = Integer.parseInt(matcher.group(3));
        int clients = Integer.parseInt(matcher.group(4));
        String configuration = formatConfiguration(rawFactors, clients);
        return Optional.of(new PhaseFile(path, trialName, rawFactors, repetition, clients, configuration));
    }

    private static String formatConfiguration(String rawFactors, int clients) {
        String baseFactors = FACTOR_PAIR_PATTERN.matcher(rawFactors).results()
                .map(pair -> pair.group(1) + "=" + pair.group(2))
                .collect(Collectors.joining(","));
        return baseFactors + ",clients=" + clients;
    }

    static TrialMetrics readPhaseFile(Path csvGzFile) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(csvGzFile)), StandardCharsets.UTF_8))) {
            String headerLine = reader.readLine();
            if (headerLine == null) {
                throw new IllegalArgumentException(csvGzFile + ": CSV file is empty (missing header)");
            }
            if (!headerLine.isEmpty() && headerLine.charAt(0) == UTF8_BOM) {
                headerLine = headerLine.substring(1);
            }
            Map<String, Integer> columns = parseHeader(csvGzFile, headerLine);
            int expectedColumns = columns.size();
            int instantIdx = columns.get(COLUMN_INSTANT);
            int statusIdx = columns.get(COLUMN_STATUS);
            int latencyIdx = columns.get(COLUMN_LATENCY_US);
            int errorKindIdx = columns.get(COLUMN_ERROR_KIND);

            List<Double> okLatenciesMillis = new ArrayList<>();
            Instant earliest = null;
            Instant latest = null;
            long errors = 0L;
            long timeouts = 0L;
            long lineNumber = 1L;
            String line;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.isBlank()) {
                    continue;
                }
                List<String> fields = parseCsvLine(line, csvGzFile, lineNumber);
                if (fields.size() != expectedColumns) {
                    throw new IllegalArgumentException(
                            csvGzFile + " line " + lineNumber + ": expected " + expectedColumns
                                    + " columns, found " + fields.size());
                }
                Instant instant = parseInstant(fields.get(instantIdx), csvGzFile, lineNumber);
                if (earliest == null || instant.isBefore(earliest)) {
                    earliest = instant;
                }
                if (latest == null || instant.isAfter(latest)) {
                    latest = instant;
                }
                String rawStatus = fields.get(statusIdx).strip();
                String rawLatency = fields.get(latencyIdx).strip();
                String errorKind = fields.get(errorKindIdx).strip().toLowerCase(Locale.ROOT);
                switch (errorKind) {
                    case ERROR_NONE, "" -> {
                        int status = parseHttpStatus(rawStatus, csvGzFile, lineNumber);
                        if (status == HTTP_OK) {
                            long latencyMicros = parseNonNegativeLong(rawLatency, csvGzFile, lineNumber);
                            okLatenciesMillis.add(latencyMicros / MICROS_PER_MILLI);
                        } else if (errorKind.isEmpty()) {
                            errors++;
                        } else {
                            throw new IllegalArgumentException(
                                    csvGzFile + " line " + lineNumber
                                            + ": error_kind 'none' requires HTTP 200, got " + status);
                        }
                    }
                    case ERROR_HTTP -> {
                        int status = parseHttpStatus(rawStatus, csvGzFile, lineNumber);
                        if (status == HTTP_OK) {
                            throw new IllegalArgumentException(
                                    csvGzFile + " line " + lineNumber
                                            + ": error_kind 'http_error' must not have HTTP 200");
                        }
                        errors++;
                    }
                    case ERROR_CONNECTION -> errors++;
                    case ERROR_TIMEOUT -> timeouts++;
                    default -> throw new IllegalArgumentException(
                            csvGzFile + " line " + lineNumber + ": unsupported error_kind '" + errorKind + "'");
                }
            }

            double throughput = computeThroughput(okLatenciesMillis.size(), earliest, latest);
            return new TrialMetrics(List.copyOf(okLatenciesMillis), throughput, errors, timeouts);
        }
    }

    private static Map<String, Integer> parseHeader(Path file, String headerLine) {
        List<String> headers = parseCsvLine(headerLine, file, 1L);
        Map<String, Integer> columns = new LinkedHashMap<>();
        for (int i = 0; i < headers.size(); i++) {
            String name = headers.get(i).strip();
            if (name.isEmpty()) {
                throw new IllegalArgumentException(file + " line 1: blank column name at index " + i);
            }
            if (columns.putIfAbsent(name, i) != null) {
                throw new IllegalArgumentException(file + " line 1: duplicate column '" + name + "'");
            }
        }
        List<String> missing = REQUIRED_COLUMNS.stream().filter(col -> !columns.containsKey(col)).toList();
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException(file + " line 1: missing required columns " + missing);
        }
        return columns;
    }

    private static double computeThroughput(int okCount, Instant earliest, Instant latest) {
        if (okCount == 0 || earliest == null || latest == null) {
            return 0.0;
        }
        long spanNanos = Duration.between(earliest, latest).toNanos();
        if (spanNanos <= 0L) {
            return 0.0;
        }
        return okCount / (spanNanos / NANOS_PER_SECOND);
    }

    private static void appendConfigurationRows(Path summaryCsv, String configuration, List<TrialMetrics> trials)
            throws IOException {
        List<Double> throughputs = trials.stream().map(TrialMetrics::throughputRequestsPerSecond).toList();
        SummaryStats.appendToSummary(
                summaryCsv, THROUGHPUT, configuration,
                SummaryStats.overRepetitions(throughputs, throughputs), REQUESTS_PER_SECOND);

        List<TrialMetrics> withOk = trials.stream().filter(TrialMetrics::hasSuccessfulRequests).toList();
        if (!withOk.isEmpty()) {
            List<Double> pooledLatencies = withOk.stream()
                    .flatMap(trial -> trial.okLatenciesMillis().stream())
                    .toList();
            List<Double> perTrialMeans = withOk.stream()
                    .map(trial -> SummaryStats.calculate(trial.okLatenciesMillis()).mean())
                    .toList();
            List<Double> perTrialP95s = withOk.stream()
                    .map(trial -> SummaryStats.calculate(trial.okLatenciesMillis()).p95())
                    .toList();
            List<Double> perTrialMaxes = withOk.stream()
                    .map(TrialMetrics::maxLatencyMillis)
                    .toList();

            SummaryStats.appendToSummary(
                    summaryCsv, LATENCY_MEAN, configuration,
                    SummaryStats.overRepetitions(perTrialMeans, pooledLatencies), MILLISECONDS);
            SummaryStats.appendToSummary(
                    summaryCsv, LATENCY_P95, configuration,
                    SummaryStats.overRepetitions(perTrialP95s, pooledLatencies), MILLISECONDS);
            SummaryStats.appendToSummary(
                    summaryCsv, LATENCY_MAX, configuration,
                    SummaryStats.overRepetitions(perTrialMaxes, pooledLatencies), MILLISECONDS);
        }

        List<Double> errorCounts = trials.stream().map(trial -> (double) trial.errors()).toList();
        SummaryStats.appendToSummary(
                summaryCsv, ERRORS, configuration,
                SummaryStats.overRepetitions(errorCounts, errorCounts), REQUESTS);

        List<Double> timeoutCounts = trials.stream().map(trial -> (double) trial.timeouts()).toList();
        SummaryStats.appendToSummary(
                summaryCsv, TIMEOUTS, configuration,
                SummaryStats.overRepetitions(timeoutCounts, timeoutCounts), REQUESTS);
    }

    private static Instant parseInstant(String raw, Path file, long lineNumber) {
        String trimmed = raw.strip();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(file + " line " + lineNumber + ": blank instant");
        }
        try {
            return Instant.parse(trimmed);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(
                    file + " line " + lineNumber + ": invalid instant '" + trimmed + "'", e);
        }
    }

    private static int parseHttpStatus(String raw, Path file, long lineNumber) {
        if (raw.isEmpty()) {
            throw new IllegalArgumentException(file + " line " + lineNumber + ": missing HTTP status");
        }
        int status;
        try {
            status = Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    file + " line " + lineNumber + ": invalid HTTP status '" + raw + "'", e);
        }
        if (status < MIN_HTTP_STATUS || status > MAX_HTTP_STATUS) {
            throw new IllegalArgumentException(
                    file + " line " + lineNumber + ": HTTP status out of range 100..599: " + status);
        }
        return status;
    }

    private static long parseNonNegativeLong(String raw, Path file, long lineNumber) {
        if (raw.isEmpty()) {
            throw new IllegalArgumentException(file + " line " + lineNumber + ": missing latency_us");
        }
        long value;
        try {
            value = Long.parseLong(raw);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    file + " line " + lineNumber + ": invalid latency_us '" + raw + "'", e);
        }
        if (value < 0L) {
            throw new IllegalArgumentException(
                    file + " line " + lineNumber + ": latency_us must be non-negative: " + value);
        }
        return value;
    }

    private static List<String> parseCsvLine(String line, Path file, long lineNumber) {
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        boolean afterClosingQuote = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        current.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                        afterClosingQuote = true;
                    }
                } else {
                    current.append(ch);
                }
            } else if (afterClosingQuote) {
                if (ch == ',') {
                    fields.add(current.toString());
                    current.setLength(0);
                    afterClosingQuote = false;
                } else {
                    throw new IllegalArgumentException(
                            file + " line " + lineNumber + ": unexpected character after closing quote");
                }
            } else if (ch == ',') {
                fields.add(current.toString());
                current.setLength(0);
            } else if (ch == '"' && current.isEmpty()) {
                inQuotes = true;
            } else if (ch == '"') {
                throw new IllegalArgumentException(
                        file + " line " + lineNumber + ": unescaped quote in unquoted CSV field");
            } else {
                current.append(ch);
            }
        }
        if (inQuotes) {
            throw new IllegalArgumentException(file + " line " + lineNumber + ": unclosed quoted CSV field");
        }
        fields.add(current.toString());
        return fields;
    }

    private static List<String> sortTokens(String rawFactors) {
        return List.of(rawFactors.split("-"));
    }

    private static int compareTokens(List<String> first, List<String> second) {
        int limit = Math.min(first.size(), second.size());
        for (int i = 0; i < limit; i++) {
            String left = first.get(i);
            String right = second.get(i);
            int cmp = DIGITS.matcher(left).matches() && DIGITS.matcher(right).matches()
                    ? new BigInteger(left).compareTo(new BigInteger(right))
                    : left.compareTo(right);
            if (cmp != 0) {
                return cmp;
            }
        }
        return Integer.compare(first.size(), second.size());
    }
}
