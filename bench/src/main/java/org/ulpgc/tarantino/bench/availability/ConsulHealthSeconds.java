package org.ulpgc.tarantino.bench.availability;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The Consul state of each {@code tarantino-query} instance during each second of the load, for {@code timeline.csv}
 * (SPEC §8.4): the last poll of {@code health.csv} (§9) that began before the second ends, on the operator machine's
 * clock, where {@code bench health} runs. A poll reads as {@code <worker_id>:<state>} for each instance, empty when
 * Consul listed none, and {@code unanswered:<error_kind>} when Consul did not answer it. A row that stops early, as the
 * row with only {@code instant} of a poll without instances may, reads its missing fields as empty. Empty before the
 * first poll and without {@code health.csv}.
 */
final class ConsulHealthSeconds {

    static final String FILE = "health.csv";
    static final String HEADER = "instant,worker_id,state,error_kind";
    static final String UNANSWERED = "unanswered:";

    private static final String FIELD_SEPARATOR = ",";
    private static final String STATE_SEPARATOR = ":";
    private static final String INSTANCE_SEPARATOR = ";";
    private static final String NONE = "";
    private static final int INSTANT = 0;
    private static final int WORKER_ID = 1;
    private static final int STATE = 2;
    private static final int ERROR_KIND = 3;
    private static final Duration SECOND = Duration.ofSeconds(1);

    private final NavigableMap<Instant, String> polls;

    private ConsulHealthSeconds(NavigableMap<Instant, String> polls) {
        this.polls = polls;
    }

    static ConsulHealthSeconds read(Path runDirectory) {
        Path file = runDirectory.resolve(FILE);
        if (!Files.exists(file)) {
            return of(List.of());
        }
        try (Stream<String> lines = Files.lines(file)) {
            return of(lines.toList());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static ConsulHealthSeconds of(List<String> lines) {
        Map<Instant, List<String[]>> rowsByPoll = lines.stream()
                .filter(line -> !line.isBlank() && !line.equals(HEADER))
                .map(line -> line.split(FIELD_SEPARATOR, -1))
                .collect(Collectors.groupingBy(fields -> Instant.parse(fields[INSTANT]), TreeMap::new, Collectors.toList()));
        return new ConsulHealthSeconds(rowsByPoll.entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, poll -> render(poll.getValue()), (first, second) -> first, TreeMap::new)));
    }

    boolean isEmpty() {
        return polls.isEmpty();
    }

    String at(Instant second) {
        return Optional.ofNullable(polls.lowerEntry(second.plus(SECOND))).map(Map.Entry::getValue).orElse(NONE);
    }

    private static String render(List<String[]> poll) {
        return poll.stream()
                .map(fields -> field(fields, ERROR_KIND))
                .filter(errorKind -> !errorKind.isEmpty())
                .findFirst()
                .map(errorKind -> UNANSWERED + errorKind)
                .orElseGet(() -> instances(poll));
    }

    private static String instances(List<String[]> poll) {
        return poll.stream()
                .filter(fields -> !field(fields, WORKER_ID).isEmpty())
                .map(fields -> field(fields, WORKER_ID) + STATE_SEPARATOR + field(fields, STATE))
                .sorted()
                .collect(Collectors.joining(INSTANCE_SEPARATOR));
    }

    private static String field(String[] fields, int index) {
        return index < fields.length ? fields[index] : NONE;
    }
}
