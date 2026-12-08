package org.ulpgc.tarantino.bench.record;

import org.ulpgc.tarantino.bench.containers.HostStats;
import org.ulpgc.tarantino.bench.containers.StatsRecorder;
import org.ulpgc.tarantino.bench.containers.StatsTool;
import org.ulpgc.tarantino.bench.manifest.SshCommandRunner;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The two SSH streams {@code bench record} keeps open to one node (SPEC §9): {@code docker stats} into
 * {@code nodes/<node>/stats.csv}, and a loop over {@code /proc} into {@code nodes/<node>/host.csv}. Every row is
 * flushed when written, so stopping the recording at any moment keeps the samples read so far.
 */
final class NodeRecorder {

    static final String NODES = "nodes";

    private static final String DOCKER_STATS = "docker stats --format '{{json .}}'";
    private static final Pattern INTERFACE_NAME = Pattern.compile("[A-Za-z0-9_.-]+");
    private static final String HOST_LOOP = "nproc; while :; do grep '^cpu ' /proc/stat; "
            + "grep -E '^(MemTotal|MemAvailable):' /proc/meminfo; grep -E '^ *%s:' /proc/net/dev; echo %s; sleep 1; done";

    private final String sshDestination;
    private final String networkInterface;
    private final Path directory;
    private final LineStreams streams;
    private final Clock clock;

    NodeRecorder(String name, String sshDestination, String networkInterface, Path runDirectory, LineStreams streams, Clock clock) {
        if (!INTERFACE_NAME.matcher(networkInterface).matches()) {
            throw new IllegalArgumentException("Not an interface name for node " + name + ": " + networkInterface);
        }
        this.sshDestination = sshDestination;
        this.networkInterface = networkInterface;
        this.directory = runDirectory.resolve(NODES).resolve(name);
        this.streams = streams;
        this.clock = clock;
    }

    long recordContainers() {
        createDirectory();
        return new StatsRecorder(clock).record(streams.open(SshCommandRunner.command(sshDestination, DOCKER_STATS)),
                directory.resolve(StatsTool.FILE_NAME));
    }

    long recordHost() {
        createDirectory();
        String loop = HOST_LOOP.formatted(networkInterface, ProcReadings.END_OF_READING);
        Path csv = directory.resolve(HostStats.FILE_NAME);
        boolean newFile = Files.notExists(csv);
        ProcReadings readings = new ProcReadings();
        try (BufferedReader lines = streams.open(SshCommandRunner.command(sshDestination, loop));
             BufferedWriter rows = Files.newBufferedWriter(csv, StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
            if (newFile) {
                writeLine(rows, NodeHostSample.CSV_HEADER);
            }
            long written = 0;
            for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                Optional<NodeHostSample> sample = readings.read(line, clock.instant());
                if (sample.isPresent()) {
                    writeLine(rows, sample.get().csvRow());
                    written++;
                }
            }
            return written;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void createDirectory() {
        try {
            Files.createDirectories(directory);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void writeLine(BufferedWriter rows, String line) throws IOException {
        rows.write(line);
        rows.newLine();
        rows.flush();
    }
}
