package org.ulpgc.tarantino.bench.network;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The network of a session (SPEC §9): for every ordered pair of its computers, a server on the second and a measure
 * from the first, one pair at a time, into {@code network.csv}. A pair that fails is logged and left out, and the
 * survey goes on with the next one.
 */
final class NetworkSurvey {

    static final String FILE_NAME = "network.csv";
    static final String HEADER = "from,to,rtt_p50_us,rtt_p99_us,throughput_mib_s";

    private static final Logger LOGGER = LoggerFactory.getLogger(NetworkSurvey.class);

    private final List<Computer> computers;
    private final int port;

    NetworkSurvey(List<Computer> computers, int port) {
        this.computers = List.copyOf(computers);
        this.port = port;
    }

    /** Writes the rows of the pairs it measured and answers how many pairs failed. */
    int writeInto(Path runDirectory) {
        List<String> rows = new ArrayList<>();
        int failed = 0;
        for (Computer from : computers) {
            for (Computer to : computers) {
                if (from == to) {
                    continue;
                }
                try {
                    rows.add(from.name() + "," + to.name() + "," + measure(from, to).csvValues());
                } catch (IOException | RuntimeException e) {
                    LOGGER.error("Could not measure the link from {} to {}: {}", from.name(), to.name(), e.getMessage());
                    failed++;
                }
            }
        }
        write(runDirectory.resolve(FILE_NAME), rows);
        return failed;
    }

    private LinkMeasure measure(Computer from, Computer to) throws IOException {
        LOGGER.info("Measuring the link from {} to {}", from.name(), to.name());
        try (Computer.ServerRun server = to.serve(port)) {
            LinkMeasure link = from.measure(to.address(), server.port());
            server.awaitEnd();
            return link;
        }
    }

    private static void write(Path csv, List<String> rows) {
        try {
            Files.writeString(csv, Stream.concat(Stream.of(HEADER), rows.stream()).map(row -> row + "\n").collect(Collectors.joining()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
