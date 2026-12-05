package org.ulpgc.tarantino.bench.network;

import org.ulpgc.tarantino.bench.manifest.CommandRunner;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * A node of the session, reached over SSH: each end of a measure runs there in a container of {@code tarantino-bench},
 * with host networking, as {@code bench network-server} or {@code bench network-client} (SPEC §9).
 */
record SshComputer(String name, String address, String benchImage, CommandRunner runner) implements Computer {

    @Override
    public ServerRun serve(int port) throws IOException {
        Process server = new ProcessBuilder(command("network-server", String.valueOf(port)))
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
                awaitOrEnd(server);
            }

            @Override
            public void close() {
                server.destroyForcibly();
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

    /** {@code ssh -n -o BatchMode=yes <address> docker run --rm --network host <image> <bench arguments>}. */
    List<String> command(String... benchArguments) {
        String remote = String.join(" ", "docker", "run", "--rm", "--network", "host", benchImage, String.join(" ", benchArguments));
        return List.of("ssh", "-n", "-o", "BatchMode=yes", address, remote);
    }

    private static void awaitOrEnd(Process server) {
        try {
            if (!server.waitFor(NetworkProbe.SOCKET_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
                server.destroyForcibly();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            server.destroyForcibly();
        }
    }
}
