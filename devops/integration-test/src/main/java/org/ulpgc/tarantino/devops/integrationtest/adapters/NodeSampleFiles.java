package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.ulpgc.tarantino.bench.containers.ContainerStats;
import org.ulpgc.tarantino.bench.containers.HostStats;
import org.ulpgc.tarantino.bench.containers.StatsTool;
import org.ulpgc.tarantino.bench.record.NodeHostSample;
import org.ulpgc.tarantino.bench.record.ProcReadings;
import org.ulpgc.tarantino.bench.record.RecordTool;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * One node's {@code nodes/<node>/stats.csv} and {@code host.csv}, written from the lines of its two
 * {@code monitor.node-samples} jobs as {@code bench record} wrote them, each row stamped when it arrives and written at
 * once; {@code host.csv} ends with the {@code source} its job named (SPEC §9, §14.4).
 */
final class NodeSampleFiles {

    private static final String SOURCE = "source ";
    private static final String SOURCE_COLUMN = ",source";
    private static final String SEPARATOR = ",";

    private final Path directory;
    private final Clock clock;

    NodeSampleFiles(Path runDirectory, String node, Clock clock) {
        this.directory = runDirectory.resolve(RecordTool.NODES).resolve(node);
        this.clock = clock;
    }

    Consumer<String> containers() {
        Path csv = directory.resolve(StatsTool.FILE_NAME);
        return line -> ContainerStats.parse(line, clock.instant()).ifPresent(stats -> append(csv, ContainerStats.CSV_HEADER, stats.csvRow()));
    }

    Consumer<String> host() {
        Path csv = directory.resolve(HostStats.FILE_NAME);
        ProcReadings readings = new ProcReadings();
        AtomicReference<String> source = new AtomicReference<>("");
        return line -> {
            if (line.startsWith(SOURCE)) {
                source.set(line.substring(SOURCE.length()).strip());
                return;
            }
            readings.read(line, clock.instant()).map(NodeHostSample::csvRow)
                    .ifPresent(row -> append(csv, NodeHostSample.CSV_HEADER + SOURCE_COLUMN, row + SEPARATOR + source.get()));
        };
    }

    private static void append(Path csv, String header, String row) {
        try {
            Files.createDirectories(csv.getParent());
            String lines = (Files.notExists(csv) ? header + System.lineSeparator() : "") + row + System.lineSeparator();
            Files.writeString(csv, lines, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException unwritable) {
            throw new UncheckedIOException(unwritable);
        }
    }
}
