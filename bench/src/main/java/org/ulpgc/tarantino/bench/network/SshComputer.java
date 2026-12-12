package org.ulpgc.tarantino.bench.network;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.manifest.CommandRunner;
import org.ulpgc.tarantino.bench.manifest.SshCommandRunner;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A node of the session, reached over SSH: each end of a measure runs there in a container of {@code tarantino-bench},
 * with host networking, as {@code bench network-server} or {@code bench network-client} (SPEC §9). Killing the local
 * {@code ssh} does not stop the remote container, so a server that has to be ended is also removed by its name.
 */
record SshComputer(String name, String address, String sshDestination, String benchImage, CommandRunner runner) implements Computer {

    static final String SERVER_CONTAINER = "tarantino-network-server";

    private static final Logger LOGGER = LoggerFactory.getLogger(SshComputer.class);

    @Override
    public ServerRun serve(int port) throws IOException {
        Process server = new ProcessBuilder(command(List.of("--name", SERVER_CONTAINER), "network-server", String.valueOf(port)))
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .start();
        return new ServerRun() {
            @Override
            public int port() {
                return port;
            }

            @Override
            public void awaitEnd() {
                if (!endedWithinTimeout(server)) {
                    end(server);
                }
            }

            @Override
            public void close() {
                end(server);
            }
        };
    }

    @Override
    public LinkMeasure measure(String host, int port) {
        List<String> lines = runner.output(command("network-client", host, String.valueOf(port))).lines()
                .filter(line -> !line.isBlank())
                .toList();
        return LinkMeasure.parse(lines.getLast());
    }

    /** {@code ssh -n -o BatchMode=yes <ssh destination> docker run --rm --network host <image> <bench arguments>}. */
    List<String> command(String... benchArguments) {
        return command(List.of(), benchArguments);
    }

    /** The same, with these options of {@code docker run} before {@code --network}. */
    List<String> command(List<String> runOptions, String... benchArguments) {
        String remote = Stream.of(List.of("docker", "run", "--rm"), runOptions, List.of("--network", "host", benchImage), List.of(benchArguments))
                .flatMap(List::stream)
                .collect(Collectors.joining(" "));
        return ssh(remote);
    }

    /** {@code ssh -n -o BatchMode=yes <ssh destination> docker rm -f tarantino-network-server}. */
    List<String> removeServerCommand() {
        return ssh("docker rm -f " + SERVER_CONTAINER);
    }

    private List<String> ssh(String remote) {
        return SshCommandRunner.command(sshDestination, remote);
    }

    private void end(Process server) {
        if (!server.isAlive()) {
            return;
        }
        server.destroyForcibly();
        try {
            runner.output(removeServerCommand());
        } catch (RuntimeException e) {
            LOGGER.warn("Could not remove {} on {}: {}", SERVER_CONTAINER, name, e.getMessage());
        }
    }

    private static boolean endedWithinTimeout(Process server) {
        try {
            return server.waitFor(NetworkProbe.SOCKET_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
