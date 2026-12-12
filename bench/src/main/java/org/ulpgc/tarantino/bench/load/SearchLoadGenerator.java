package org.ulpgc.tarantino.bench.load;

import org.ulpgc.tarantino.common.config.ToolEnvironment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.load.LoadRecord.ErrorKind;
import org.ulpgc.tarantino.bench.load.LoadRecord.LoadSummary;
import org.ulpgc.tarantino.bench.run.RunContext;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import java.util.zip.GZIPOutputStream;

/**
 * {@code bench load}: closed-loop Stage 3 search load generator writing one CSV row per measured request to
 * {@code load/<trial>-<phase>.csv.gz} (SPEC §4.7, §6.1, §6.3 and §9). Clients split evenly across the configured
 * gateway URLs, iterate {@code workload/queries.txt} in circular order using {@code GET /documents/{words}} without
 * client-side retries, and mark one in 100 measured requests with {@code X-Tarantino-Trace: 1}.
 */
public class SearchLoadGenerator {

    public static final Duration DEFAULT_WARMUP = Duration.ofSeconds(10);
    public static final Duration DEFAULT_MEASUREMENT = Duration.ofSeconds(30);
    public static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(20);
    public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(5);
    public static final int DEFAULT_TRACE_EVERY = 100;

    static final int DONE = 0;
    static final int FAILED = 1;
    static final int WRONG_USAGE = 2;

    private static final Logger LOGGER = LoggerFactory.getLogger(SearchLoadGenerator.class);
    private static final String WARMUP_VARIABLE = "TARANTINO_WARMUP_SECONDS";
    private static final String MEASUREMENT_VARIABLE = "TARANTINO_MEASUREMENT_SECONDS";
    private static final String REQUEST_TIMEOUT_VARIABLE = "TARANTINO_REQUEST_TIMEOUT_SECONDS";
    private static final String USAGE =
            "Usage: bench load <gateway urls> <run directory> <clients> <trial-phase> [queries file]";
    private static final int MIN_ARGUMENTS = 4;
    private static final int MAX_ARGUMENTS = 5;
    private static final int HTTP_OK = 200;
    private static final String TRIAL_SUFFIX = ".csv.gz";
    private static final String UNSAFE_FILE_CHARACTERS = "[^a-zA-Z0-9_=-]";
    private static final long NANOS_PER_MICRO = 1_000L;

    private final List<String> gatewayUrls;
    private final List<String> paths;
    private final RunContext runContext;
    private final Duration requestTimeout;
    private final int traceEvery;

    public SearchLoadGenerator(String gatewayUrls, List<String> queries, RunContext runContext) {
        this(parseGatewayUrls(gatewayUrls), queries, runContext, DEFAULT_REQUEST_TIMEOUT, DEFAULT_TRACE_EVERY);
    }

    public SearchLoadGenerator(List<String> gatewayUrls, List<String> queries, RunContext runContext) {
        this(gatewayUrls, queries, runContext, DEFAULT_REQUEST_TIMEOUT, DEFAULT_TRACE_EVERY);
    }

    public SearchLoadGenerator(
            List<String> gatewayUrls,
            List<String> queries,
            RunContext runContext,
            Duration requestTimeout,
            int traceEvery) {
        this.gatewayUrls = validateGatewayUrls(gatewayUrls);
        if (queries == null || queries.isEmpty()) {
            throw new IllegalArgumentException("At least one query is required");
        }
        this.paths = queries.stream().map(LoadRecord::documentsPath).toList();
        if (runContext == null) {
            throw new IllegalArgumentException("RunContext is required");
        }
        this.runContext = runContext;
        if (requestTimeout == null || requestTimeout.isZero() || requestTimeout.isNegative()) {
            throw new IllegalArgumentException("Request timeout must be positive");
        }
        this.requestTimeout = requestTimeout;
        if (traceEvery <= 0) {
            throw new IllegalArgumentException("traceEvery must be positive");
        }
        this.traceEvery = traceEvery;
    }

    public static List<String> loadQueries(Path queriesFile) throws IOException {
        List<String> loaded = Files.readAllLines(queriesFile, StandardCharsets.UTF_8).stream()
                .map(String::trim)
                .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                .map(SearchLoadGenerator::extractQuery)
                .filter(query -> !query.isEmpty())
                .toList();
        if (loaded.isEmpty()) {
            throw new IllegalArgumentException("No queries found in " + queriesFile);
        }
        return loaded;
    }

    /** Runs {@code concurrency} closed-loop clients and writes measured requests to {@code load/<trialPhase>.csv.gz}. */
    public LoadSummary run(int concurrency, Duration warmup, Duration measurement, String trialPhase)
            throws IOException, InterruptedException {
        validateRunInputs(concurrency, trialPhase);
        if (warmup == null || warmup.isNegative()) {
            throw new IllegalArgumentException("Warmup duration must not be negative");
        }
        if (measurement == null || measurement.isZero() || measurement.isNegative()) {
            throw new IllegalArgumentException("Measurement duration must be positive");
        }
        return execute(concurrency, trialPhase, loop -> loop.runTimed(concurrency, warmup, measurement));
    }

    /** Deterministic variant for tests: each client sends exactly {@code requestsPerClient} measured requests. */
    LoadSummary runFixedRequests(int concurrency, int requestsPerClient, String trialPhase)
            throws IOException, InterruptedException {
        validateRunInputs(concurrency, trialPhase);
        if (requestsPerClient <= 0) {
            throw new IllegalArgumentException("requestsPerClient must be positive");
        }
        return execute(concurrency, trialPhase, loop -> loop.runFixed(concurrency, requestsPerClient));
    }

    /** Entry point used by {@code Bench} without terminating the JVM. */
    public static int run(List<String> args) {
        return run(args, ToolEnvironment.current());
    }

    static int run(List<String> args, Map<String, String> environment) {
        if (args == null || args.size() < MIN_ARGUMENTS || args.size() > MAX_ARGUMENTS) {
            LOGGER.error(USAGE);
            return WRONG_USAGE;
        }
        OptionalInt clients = positiveInt(args.get(2));
        String trialPhase = args.get(3);
        if (clients.isEmpty() || trialPhase == null || trialPhase.isBlank()) {
            LOGGER.error(USAGE);
            return WRONG_USAGE;
        }
        List<String> gateways;
        Duration warmup;
        Duration measurement;
        Duration timeout;
        try {
            gateways = parseGatewayUrls(args.get(0));
            warmup = durationSeconds(environment, WARMUP_VARIABLE, DEFAULT_WARMUP, true);
            measurement = durationSeconds(environment, MEASUREMENT_VARIABLE, DEFAULT_MEASUREMENT, false);
            timeout = durationSeconds(environment, REQUEST_TIMEOUT_VARIABLE, DEFAULT_REQUEST_TIMEOUT, false);
        } catch (IllegalArgumentException invalid) {
            LOGGER.error("Invalid configuration: {}", invalid.getMessage());
            return WRONG_USAGE;
        }
        try {
            Path queriesFile = args.size() == MAX_ARGUMENTS ? Paths.get(args.get(4)) : findQueriesFile();
            if (!Files.isRegularFile(queriesFile)) {
                LOGGER.error("Queries file not found: {}", queriesFile);
                return WRONG_USAGE;
            }
            List<String> queries = loadQueries(queriesFile);
            RunContext context = RunContext.fromPath(Paths.get(args.get(1)));
            SearchLoadGenerator generator = new SearchLoadGenerator(gateways, queries, context, timeout, DEFAULT_TRACE_EVERY);
            LoadSummary summary = generator.run(clients.getAsInt(), warmup, measurement, trialPhase);
            LOGGER.info("Load phase {} finished: total={}, ok={}, errors={}, timeouts={}, max_us={}, file={}",
                    trialPhase, summary.totalRequests(), summary.okRequests(), summary.searchErrors(),
                    summary.searchTimeouts(), summary.searchLatencyMaxMicros(), summary.outputFile());
            return DONE;
        } catch (IllegalArgumentException invalid) {
            LOGGER.error("Invalid arguments: {}", invalid.getMessage());
            return WRONG_USAGE;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            LOGGER.error("Load generator interrupted");
            return FAILED;
        } catch (Exception failure) {
            LOGGER.error("Load generator failed: {}", failure.getMessage(), failure);
            return FAILED;
        }
    }

    public static void main(String[] args) {
        System.exit(run(List.of(args)));
    }

    private LoadSummary execute(int concurrency, String trialPhase, LoopRunner runner)
            throws IOException, InterruptedException {
        Path trialFile = runContext.loadDirectory()
                .resolve(trialPhase.replaceAll(UNSAFE_FILE_CHARACTERS, "_") + TRIAL_SUFFIX);
        Duration connectTimeout = requestTimeout.compareTo(DEFAULT_CONNECT_TIMEOUT) < 0
                ? requestTimeout
                : DEFAULT_CONNECT_TIMEOUT;
        LOGGER.info("Starting closed-loop load generator: {} clients across {} gateway(s) into {}",
                concurrency, gatewayUrls.size(), trialFile);
        try (HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
             BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(
                     new GZIPOutputStream(Files.newOutputStream(
                             trialFile, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)),
                     StandardCharsets.UTF_8))) {
            writer.write(LoadRecord.CSV_HEADER);
            writer.write('\n');
            ClosedLoop loop = new ClosedLoop(httpClient, writer);
            runner.run(loop);
            writer.flush();
            return loop.summary(trialFile);
        }
    }

    private static void validateRunInputs(int concurrency, String trialPhase) {
        if (concurrency <= 0) {
            throw new IllegalArgumentException("Concurrency must be positive");
        }
        if (trialPhase == null || trialPhase.isBlank()) {
            throw new IllegalArgumentException("Trial phase must not be blank");
        }
    }

    static List<String> parseGatewayUrls(String rawUrls) {
        if (rawUrls == null || rawUrls.isBlank()) {
            throw new IllegalArgumentException("At least one gateway URL is required");
        }
        List<String> urls = Arrays.stream(rawUrls.split(","))
                .map(String::trim)
                .filter(entry -> !entry.isEmpty())
                .toList();
        return validateGatewayUrls(urls);
    }

    private static List<String> validateGatewayUrls(List<String> urls) {
        if (urls == null || urls.isEmpty()) {
            throw new IllegalArgumentException("At least one gateway URL is required");
        }
        return urls.stream().map(SearchLoadGenerator::normalizeUrl).toList();
    }

    private static String normalizeUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Gateway URL must not be blank");
        }
        String trimmed = raw.trim();
        URI uri = URI.create(trimmed);
        String scheme = uri.getScheme();
        if ((!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))
                || uri.getHost() == null || uri.getHost().isBlank()) {
            throw new IllegalArgumentException("Gateway URL must be http(s) with a host: " + raw);
        }
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    private static String extractQuery(String line) {
        int colonIndex = line.indexOf(':');
        return colonIndex >= 0 ? line.substring(colonIndex + 1).trim() : line.trim();
    }

    private static OptionalInt positiveInt(String number) {
        if (number == null) {
            return OptionalInt.empty();
        }
        try {
            int value = Integer.parseInt(number.trim());
            return value > 0 ? OptionalInt.of(value) : OptionalInt.empty();
        } catch (NumberFormatException invalid) {
            return OptionalInt.empty();
        }
    }

    private static Duration durationSeconds(
            Map<String, String> environment, String variable, Duration fallback, boolean allowZero) {
        String raw = environment == null ? null : environment.get(variable);
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        long seconds;
        try {
            seconds = Long.parseLong(raw.trim());
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException(variable + " must be an integer number of seconds: " + raw);
        }
        if (allowZero ? seconds < 0L : seconds <= 0L) {
            throw new IllegalArgumentException(variable + " has invalid duration: " + seconds);
        }
        return Duration.ofSeconds(seconds);
    }

    private static Path findQueriesFile() {
        List<Path> candidates = List.of(
                Paths.get("workload/queries.txt"),
                Paths.get("../workload/queries.txt"),
                Paths.get("../../workload/queries.txt"));
        return candidates.stream()
                .filter(Files::isRegularFile)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Could not find workload/queries.txt"));
    }

    @FunctionalInterface
    private interface LoopRunner {
        void run(ClosedLoop loop) throws IOException, InterruptedException;
    }

    private final class ClosedLoop {

        private final HttpClient client;
        private final BufferedWriter writer;
        private final AtomicBoolean recording = new AtomicBoolean();
        private final AtomicBoolean stop = new AtomicBoolean();
        private final AtomicLong measuredSequence = new AtomicLong();
        private final AtomicLong totalRequests = new AtomicLong();
        private final AtomicLong okRequests = new AtomicLong();
        private final AtomicLong searchErrors = new AtomicLong();
        private final AtomicLong searchTimeouts = new AtomicLong();
        private final AtomicLong maxOkLatencyMicros = new AtomicLong();
        private final AtomicReference<IOException> writeFailure = new AtomicReference<>();

        ClosedLoop(HttpClient client, BufferedWriter writer) {
            this.client = client;
            this.writer = writer;
        }

        void runTimed(int concurrency, Duration warmup, Duration measurement) throws IOException, InterruptedException {
            try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
                IntStream.range(0, concurrency).forEach(index -> executor.submit(() -> sendUntilStopped(index)));
                try {
                    if (!warmup.isZero()) {
                        LOGGER.info("Warmup phase running for {}", warmup);
                        Thread.sleep(warmup);
                    }
                    LOGGER.info("Measurement phase running for {}", measurement);
                    recording.set(true);
                    Thread.sleep(measurement);
                    recording.set(false);
                } finally {
                    stop.set(true);
                }
            }
            rethrowWriteFailure();
        }

        void runFixed(int concurrency, int requestsPerClient) throws IOException {
            recording.set(true);
            try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
                IntStream.range(0, concurrency)
                        .forEach(index -> executor.submit(() -> sendFixedCount(index, requestsPerClient)));
            } finally {
                recording.set(false);
                stop.set(true);
            }
            rethrowWriteFailure();
        }

        LoadSummary summary(Path outputFile) {
            return new LoadSummary(
                    totalRequests.get(),
                    okRequests.get(),
                    searchErrors.get(),
                    searchTimeouts.get(),
                    maxOkLatencyMicros.get(),
                    outputFile);
        }

        private void sendUntilStopped(int clientIndex) {
            String gateway = gatewayUrls.get(clientIndex % gatewayUrls.size());
            int nextQuery = clientIndex % paths.size();
            while (!stop.get() && !Thread.currentThread().isInterrupted() && writeFailure.get() == null) {
                String path = paths.get(nextQuery);
                nextQuery = (nextQuery + 1) % paths.size();
                sendOne(gateway, path);
            }
        }

        private void sendFixedCount(int clientIndex, int count) {
            String gateway = gatewayUrls.get(clientIndex % gatewayUrls.size());
            int nextQuery = clientIndex % paths.size();
            for (int sent = 0; sent < count && !Thread.currentThread().isInterrupted() && writeFailure.get() == null; sent++) {
                String path = paths.get(nextQuery);
                nextQuery = (nextQuery + 1) % paths.size();
                sendOne(gateway, path);
            }
        }

        private void sendOne(String gateway, String path) {
            boolean measured = recording.get();
            boolean traced = measured && (measuredSequence.incrementAndGet() % traceEvery == 0L);
            HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(URI.create(gateway + path))
                    .timeout(requestTimeout)
                    .GET();
            if (traced) {
                requestBuilder.header(LoadRecord.HEADER_TRACE, LoadRecord.TRACE_VALUE);
            }
            HttpRequest request = requestBuilder.build();
            Instant sendInstant = Instant.now();
            long startNanos = System.nanoTime();
            LoadRecord record = dispatch(request, sendInstant, path, startNanos);
            if (record == null || !measured) {
                return;
            }
            updateCounters(record);
            try {
                synchronized (writer) {
                    writer.write(record.toCsvLine());
                    writer.write('\n');
                }
            } catch (IOException failure) {
                writeFailure.compareAndSet(null, failure);
                stop.set(true);
            }
        }

        private LoadRecord dispatch(HttpRequest request, Instant sendInstant, String path, long startNanos) {
            try {
                HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
                long latencyMicros = Math.max(0L, (System.nanoTime() - startNanos) / NANOS_PER_MICRO);
                int status = response.statusCode();
                ErrorKind kind = status == HTTP_OK ? ErrorKind.NONE : ErrorKind.HTTP_ERROR;
                return new LoadRecord(
                        sendInstant,
                        path,
                        status,
                        latencyMicros,
                        header(response, LoadRecord.HEADER_REQUEST_ID),
                        header(response, LoadRecord.HEADER_WORKER),
                        header(response, LoadRecord.HEADER_NODE),
                        header(response, LoadRecord.HEADER_INDEX_VERSION),
                        header(response, LoadRecord.HEADER_COMPUTED_BY),
                        kind);
            } catch (HttpTimeoutException timeout) {
                long latencyMicros = Math.max(0L, (System.nanoTime() - startNanos) / NANOS_PER_MICRO);
                return new LoadRecord(sendInstant, path, null, latencyMicros, "", "", "", "", "", ErrorKind.TIMEOUT);
            } catch (IOException transport) {
                long latencyMicros = Math.max(0L, (System.nanoTime() - startNanos) / NANOS_PER_MICRO);
                return new LoadRecord(sendInstant, path, null, latencyMicros, "", "", "", "", "", ErrorKind.CONNECTION_ERROR);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                if (stop.get()) {
                    return null;
                }
                long latencyMicros = Math.max(0L, (System.nanoTime() - startNanos) / NANOS_PER_MICRO);
                return new LoadRecord(sendInstant, path, null, latencyMicros, "", "", "", "", "", ErrorKind.CONNECTION_ERROR);
            }
        }

        private void updateCounters(LoadRecord record) {
            totalRequests.incrementAndGet();
            switch (record.errorKind()) {
                case NONE -> {
                    okRequests.incrementAndGet();
                    maxOkLatencyMicros.accumulateAndGet(record.latencyMicros(), Math::max);
                }
                case HTTP_ERROR, CONNECTION_ERROR -> searchErrors.incrementAndGet();
                case TIMEOUT -> searchTimeouts.incrementAndGet();
            }
        }

        private void rethrowWriteFailure() throws IOException {
            IOException failure = writeFailure.get();
            if (failure != null) {
                throw failure;
            }
        }

        private static String header(HttpResponse<?> response, String name) {
            Optional<String> value = response.headers().firstValue(name);
            return value.orElse("");
        }
    }
}
