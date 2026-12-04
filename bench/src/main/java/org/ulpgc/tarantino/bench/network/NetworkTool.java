package org.ulpgc.tarantino.bench.network;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.List;
import java.util.Optional;

/**
 * {@code bench network-server <port>} and {@code bench network-client <host> <port>}: the two ends of one measure of
 * SPEC §9, which {@code bench network} starts on each ordered pair of the session's computers. The client prints its
 * measure on standard output as {@code rtt_p50_us,rtt_p99_us,throughput_mib_s}.
 */
public final class NetworkTool {

    private static final Logger LOGGER = LoggerFactory.getLogger(NetworkTool.class);
    private static final int DONE = 0;
    private static final int FAILED = 1;
    private static final int WRONG_USAGE = 2;
    private static final int LOWEST_PORT = 1;
    private static final int HIGHEST_PORT = 65_535;

    private NetworkTool() {
    }

    public static int serve(List<String> args) {
        Optional<Integer> port = args.size() == 1 ? port(args.getFirst()) : Optional.empty();
        if (port.isEmpty()) {
            LOGGER.error("Usage: bench network-server <port>");
            return WRONG_USAGE;
        }
        try (ServerSocket listening = new ServerSocket(port.get())) {
            new NetworkServer(NetworkProbe.SPEC).serveOneClient(listening);
            return DONE;
        } catch (IOException e) {
            LOGGER.error("The network server on port {} failed: {}", port.get(), e.getMessage());
            return FAILED;
        }
    }

    public static int measure(List<String> args) {
        Optional<Integer> port = args.size() == 2 ? port(args.get(1)) : Optional.empty();
        if (port.isEmpty()) {
            LOGGER.error("Usage: bench network-client <host> <port>");
            return WRONG_USAGE;
        }
        try {
            System.out.println(new NetworkClient(NetworkProbe.SPEC).measure(args.getFirst(), port.get()).csvValues());
            return DONE;
        } catch (IOException e) {
            LOGGER.error("Could not measure the link to {}:{}: {}", args.getFirst(), port.get(), e.getMessage());
            return FAILED;
        }
    }

    private static Optional<Integer> port(String text) {
        try {
            int port = Integer.parseInt(text);
            return port >= LOWEST_PORT && port <= HIGHEST_PORT ? Optional.of(port) : Optional.empty();
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
