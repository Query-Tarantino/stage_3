package org.ulpgc.tarantino.bench.fault;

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
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.zip.GZIPInputStream;

/**
 * {@code load/fault-load.csv.gz} of a fault run (SPEC §9), read by the names of its columns and put back in the order
 * the open loop planned the requests, since they are written in the order they end.
 */
public final class FaultLoadFile {

    public static final Path FILE = Path.of("load", "fault-load.csv.gz");
    static final Path LIVE_FILE = Path.of("load", "fault-load.csv");

    private static final String SEQUENCE_COLUMN = "sequence";
    private static final String SCHEDULED_AT_COLUMN = "scheduled_at";
    private static final String STARTED_AT_COLUMN = "started_at";
    private static final String STATUS_COLUMN = "status";
    private static final String LATENCY_US_COLUMN = "latency_us";
    private static final String REQUEST_ID_COLUMN = "request_id";
    private static final String WORKER_COLUMN = "worker";
    private static final String NODE_COLUMN = "node";
    private static final String INDEX_VERSION_COLUMN = "index_version";
    private static final String ERROR_KIND_COLUMN = "error_kind";
    private static final String PROBE_COLUMN = "probe";
    private static final String SEPARATOR = ",";
    private static final int KEEP_EMPTY_FIELDS = -1;
    private static final String LINE_END = "\n";

    private FaultLoadFile() {
    }

    public static boolean existsIn(Path runDirectory) {
        return Files.isRegularFile(runDirectory.resolve(FILE));
    }

    public static List<LoadRequest> read(Path runDirectory) {
        try (BufferedReader lines = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(runDirectory.resolve(FILE))), StandardCharsets.UTF_8))) {
            return requests(lines.lines().toList());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The rows the load has written so far to {@code load/fault-load.csv} (SPEC §8.4), without a last line it is still
     * writing; none before it has written its header.
     */
    static List<LoadRequest> readLive(Path runDirectory) {
        Path file = runDirectory.resolve(LIVE_FILE);
        if (!Files.isRegularFile(file)) {
            return List.of();
        }
        try {
            String text = Files.readString(file);
            List<String> lines = text.substring(0, text.lastIndexOf(LINE_END) + 1).lines().toList();
            return lines.isEmpty() ? List.of() : requests(lines);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<LoadRequest> requests(List<String> lines) {
        List<String> header = List.of(lines.getFirst().split(SEPARATOR));
        Map<String, Integer> columns = IntStream.range(0, header.size()).boxed()
                .collect(Collectors.toMap(header::get, Function.identity()));
        return lines.stream()
                .skip(1)
                .filter(line -> !line.isBlank())
                .map(line -> request(columns, line.split(SEPARATOR, KEEP_EMPTY_FIELDS)))
                .sorted(Comparator.comparingLong(LoadRequest::sequence))
                .toList();
    }

    private static LoadRequest request(Map<String, Integer> columns, String[] fields) {
        Function<String, String> field = name -> fields[columns.get(name)];
        return new LoadRequest(
                Long.parseLong(field.apply(SEQUENCE_COLUMN)),
                Instant.parse(field.apply(SCHEDULED_AT_COLUMN)),
                Optional.of(field.apply(STARTED_AT_COLUMN)).filter(text -> !text.isEmpty()).map(Instant::parse),
                Optional.of(field.apply(STATUS_COLUMN)).filter(text -> !text.isEmpty())
                        .map(text -> OptionalInt.of(Integer.parseInt(text))).orElse(OptionalInt.empty()),
                Optional.of(field.apply(LATENCY_US_COLUMN)).filter(text -> !text.isEmpty())
                        .map(text -> OptionalLong.of(Long.parseLong(text))).orElse(OptionalLong.empty()),
                field.apply(REQUEST_ID_COLUMN),
                field.apply(WORKER_COLUMN),
                field.apply(NODE_COLUMN),
                field.apply(INDEX_VERSION_COLUMN),
                field.apply(ERROR_KIND_COLUMN),
                field.apply(PROBE_COLUMN));
    }
}
