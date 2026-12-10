package org.ulpgc.tarantino.devops.core.adapters;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Reads and writes the {@code KEY=VALUE} files of {@code cluster/} and {@code node.env}, as Compose reads them (SPEC §2.4). */
public final class EnvFiles {

    private static final String COMMENT = "#";
    private static final String SEPARATOR = "=";

    private EnvFiles() {
    }

    public static Map<String, String> read(Path file) {
        try {
            Map<String, String> variables = new LinkedHashMap<>();
            Files.readAllLines(file, StandardCharsets.UTF_8).stream()
                    .map(String::strip)
                    .filter(line -> !line.isEmpty() && !line.startsWith(COMMENT) && line.contains(SEPARATOR))
                    .forEach(line -> variables.put(line.substring(0, line.indexOf(SEPARATOR)), line.substring(line.indexOf(SEPARATOR) + 1)));
            return variables;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static void write(Path file, Map<String, String> variables) {
        StringBuilder content = new StringBuilder();
        variables.forEach((name, value) -> content.append(name).append(SEPARATOR).append(value).append('\n'));
        AtomicFiles.write(file, content.toString());
    }
}
