package org.ulpgc.tarantino.bench.run;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * The variables of a {@code KEY=VALUE} file the cluster scripts write (SPEC §2.4), such as {@code cluster/inventory.env}
 * and {@code ~/tarantino/session.env}: comments skipped, quotes around a value removed, the last assignment kept.
 */
public final class EnvFile {

    private static final String ASSIGNMENT = "=";
    private static final String COMMENT = "#";
    private static final String QUOTES = "^[\"']|[\"']$";

    private EnvFile() {
    }

    public static Map<String, String> read(Path file) {
        try {
            return parse(Files.readAllLines(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static Map<String, String> parse(List<String> lines) {
        return lines.stream()
                .map(String::strip)
                .filter(line -> line.contains(ASSIGNMENT) && !line.startsWith(COMMENT))
                .collect(Collectors.toMap(line -> line.substring(0, line.indexOf(ASSIGNMENT)).strip(),
                        line -> line.substring(line.indexOf(ASSIGNMENT) + 1).strip().replaceAll(QUOTES, ""),
                        (first, last) -> last, TreeMap::new));
    }
}
