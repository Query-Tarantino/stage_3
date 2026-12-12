package org.ulpgc.tarantino.bench.matrix;

import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * A {@code transition}, {@code role} or {@code task} line of SPEC §4.8 read back from a process log, whatever prefix
 * Docker and {@code slf4j-simple} put in front: its kind, its keys and where it is in the run.
 */
record LogLine(String kind, Map<String, String> fields, String file, int lineNumber) {

    static final String TRANSITION = "transition";
    static final String ROLE = "role";
    static final String TASK = "task";

    private static final Pattern LINE = Pattern.compile("(?:^|\\s)(" + TRANSITION + "|" + ROLE + "|" + TASK + ")((?: [a-z_]+=\\S*)+)\\s*$");
    private static final String KEY_VALUE = "=";
    private static final String AT = "at";

    static Optional<LogLine> parse(String text, String file, int lineNumber) {
        Matcher line = LINE.matcher(text);
        if (!line.find()) {
            return Optional.empty();
        }
        Map<String, String> fields = Arrays.stream(line.group(2).strip().split("\\s+"))
                .collect(Collectors.toMap(field -> field.substring(0, field.indexOf(KEY_VALUE)),
                        field -> field.substring(field.indexOf(KEY_VALUE) + 1), (first, second) -> first));
        return Optional.of(new LogLine(line.group(1), fields, file, lineNumber));
    }

    String field(String key) {
        return fields.getOrDefault(key, "");
    }

    boolean is(String expectedKind, String key, String value) {
        return kind.equals(expectedKind) && field(key).equals(value);
    }

    Instant at() {
        return Instant.parse(field(AT));
    }
}
