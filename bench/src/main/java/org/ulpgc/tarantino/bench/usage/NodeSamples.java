package org.ulpgc.tarantino.bench.usage;

import org.ulpgc.tarantino.bench.containers.ComposeReplica;
import org.ulpgc.tarantino.bench.containers.ContainerStats;
import org.ulpgc.tarantino.bench.containers.HostStats;
import org.ulpgc.tarantino.bench.containers.StatsTool;
import org.ulpgc.tarantino.bench.record.NodeHostSample;
import org.ulpgc.tarantino.bench.record.RecordTool;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * What {@code bench record} wrote for one node (SPEC §9): its {@code nodes/<node>/host.csv}, the whole node every
 * second, and its {@code nodes/<node>/stats.csv}, each container of a Compose service named by that service
 * ({@code worker}, {@code worker2}, {@code control}, {@code mongo}, {@code consul} or {@code gateway}), so the workers
 * and the supporting processes of the node are told apart.
 */
record NodeSamples(String node, List<NodeHostSample> host, List<ProcessSample> processes) {

    /** One row of {@code stats.csv} of a container that Compose named after its service. */
    record ProcessSample(Instant at, String process, double cpuPercent, long memoryBytes) {

        static Optional<ProcessSample> fromCsvRow(String row) {
            ContainerStats container = ContainerStats.fromCsvRow(row);
            return ComposeReplica.of(container.container()).map(replica -> new ProcessSample(
                    container.at(), replica.service(), container.cpuPercent(), container.memoryBytes()));
        }
    }

    /** Every node {@code bench record} wrote under {@code nodes/}, by name; none in a run without it. */
    static List<NodeSamples> of(Path runDirectory) {
        Path nodes = runDirectory.resolve(RecordTool.NODES);
        if (!Files.isDirectory(nodes)) {
            return List.of();
        }
        try (Stream<Path> folders = Files.list(nodes)) {
            return folders.filter(Files::isDirectory).sorted(Comparator.comparing(Path::getFileName))
                    .map(NodeSamples::read).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static NodeSamples read(Path folder) {
        return new NodeSamples(folder.getFileName().toString(),
                rows(folder.resolve(HostStats.FILE_NAME)).map(NodeHostSample::fromCsvRow).toList(),
                rows(folder.resolve(StatsTool.FILE_NAME)).map(ProcessSample::fromCsvRow).flatMap(Optional::stream).toList());
    }

    private static Stream<String> rows(Path csv) {
        if (!Files.exists(csv)) {
            return Stream.empty();
        }
        try {
            return Files.readAllLines(csv).stream().skip(1).filter(row -> !row.isBlank());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
