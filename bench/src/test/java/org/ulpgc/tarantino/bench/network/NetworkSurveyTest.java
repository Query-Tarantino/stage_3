package org.ulpgc.tarantino.bench.network;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NetworkSurveyTest {

    private static final String LOOPBACK = "127.0.0.1";
    private static final NetworkProbe SHORT = new NetworkProbe(50, 64, Duration.ofMillis(100));
    private static final int ANY_FREE_PORT = 0;

    @TempDir
    Path run;

    @Test
    void measuresEveryOrderedPairOnceInTheOrderOfTheComputers() throws IOException {
        List<Computer> computers = List.of(local("operator"), local("n1"), local("n2"));

        int failed = new NetworkSurvey(computers, ANY_FREE_PORT).writeInto(run);

        List<String> lines = Files.readAllLines(run.resolve(NetworkSurvey.FILE_NAME));
        assertEquals(0, failed);
        assertEquals(NetworkSurvey.HEADER, lines.getFirst());
        assertEquals(List.of("operator,n1", "operator,n2", "n1,operator", "n1,n2", "n2,operator", "n2,n1"),
                lines.stream().skip(1).map(NetworkSurveyTest::pair).toList());
        assertTrue(lines.stream().skip(1).allMatch(line -> LinkMeasure.parse(line.substring(pair(line).length() + 1))
                .throughputMibPerSecond() > 0), String.join("\n", lines));
    }

    @Test
    void leavesOutAndCountsThePairsOfAComputerItCannotReach() throws IOException {
        List<Computer> computers = List.of(local("operator"), new Unreachable("n1"));

        int failed = new NetworkSurvey(computers, ANY_FREE_PORT).writeInto(run);

        assertEquals(2, failed);
        assertEquals(List.of(NetworkSurvey.HEADER), Files.readAllLines(run.resolve(NetworkSurvey.FILE_NAME)));
    }

    private static LocalComputer local(String name) {
        return new LocalComputer(name, LOOPBACK, SHORT);
    }

    private static String pair(String row) {
        String[] columns = row.split(",");
        return columns[0] + "," + columns[1];
    }

    private record Unreachable(String name) implements Computer {

        @Override
        public String address() {
            return "10.255.255.1";
        }

        @Override
        public ServerRun serve(int port) throws IOException {
            throw new IOException("ssh: connect to host " + address() + " port 22: Connection timed out");
        }

        @Override
        public LinkMeasure measure(String host, int port) throws IOException {
            throw new IOException("ssh: connect to host " + address() + " port 22: Connection timed out");
        }
    }
}
