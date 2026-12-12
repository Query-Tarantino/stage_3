package org.ulpgc.tarantino.devops.monitor.adapters.samples;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * The host loop of {@code bench record} in Java, for a node on Docker Engine (SPEC §9, §14.7): the number of processors
 * once, then every second the {@code cpu} line of {@code /proc/stat}, {@code MemTotal} and {@code MemAvailable} of
 * {@code /proc/meminfo}, the interface's line of {@code /proc/net/dev} and {@link #END_OF_READING}, until interrupted.
 */
public final class ProcHostLoop {

    public static final String END_OF_READING = "end-of-reading";

    private static final String CPU = "cpu ";
    private static final Pattern MEMORY = Pattern.compile("^(MemTotal|MemAvailable):.*");
    private static final Duration EVERY = Duration.ofSeconds(1);

    private final Path proc;
    private final int processors;

    public ProcHostLoop(Path proc, int processors) {
        this.proc = proc;
        this.processors = processors;
    }

    public int print(String networkInterface, Consumer<String> lines) {
        Pattern interfaceLine = Pattern.compile("^ *" + Pattern.quote(networkInterface) + ":.*");
        lines.accept(String.valueOf(processors));
        try {
            while (true) {
                read("stat").stream().filter(line -> line.startsWith(CPU)).limit(1).forEach(lines);
                read("meminfo").stream().filter(line -> MEMORY.matcher(line).matches()).forEach(lines);
                read("net/dev").stream().filter(line -> interfaceLine.matcher(line).matches()).forEach(lines);
                lines.accept(END_OF_READING);
                Thread.sleep(EVERY);
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return 0;
        }
    }

    private List<String> read(String file) {
        try {
            return Files.readAllLines(proc.resolve(file), StandardCharsets.UTF_8);
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }
}
