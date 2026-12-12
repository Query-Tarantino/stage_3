package org.ulpgc.tarantino.devops.integrationtest.adapters.operations;

import org.ulpgc.tarantino.bench.network.NetworkTool;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * The two ends of a link measure of {@code lab-network} on a node (SPEC §9, §14.7): {@code integration-test.network-server
 * <port>}, which serves one client, and {@code integration-test.network-client <host> <port>}, which prints its measure
 * as {@code rtt_p50_us,rtt_p99_us,throughput_mib_s}. They run {@code bench network-server} and {@code network-client} in
 * this JVM, where {@code session.sh} ran them over SSH in a container.
 */
public final class NetworkEndOperation implements Operation {

    public static final String SERVER = "integration-test.network-server";
    public static final String CLIENT = "integration-test.network-client";
    private static final int WRONG_USAGE = 2;
    private static final int LOWEST_PORT = 1;
    private static final int HIGHEST_PORT = 65_535;

    private final boolean server;

    private NetworkEndOperation(boolean server) {
        this.server = server;
    }

    public static List<Operation> both() {
        return List.of(new NetworkEndOperation(true), new NetworkEndOperation(false));
    }

    @Override
    public OperationName name() {
        return OperationName.parse(server ? SERVER : CLIENT);
    }

    @Override
    public String usage() {
        return server ? SERVER + " <port>: serves one client of a link measure" : CLIENT + " <host> <port>: measures the link to that server";
    }

    @Override
    public int run(List<String> arguments, OperationOutput output) throws IOException {
        Optional<Integer> port = arguments.size() == (server ? 1 : 2) ? port(arguments.getLast()) : Optional.empty();
        if (port.isEmpty()) {
            output.line("Usage: " + usage());
            return WRONG_USAGE;
        }
        if (server) {
            NetworkTool.serveOneClient(port.get());
        } else {
            output.line(NetworkTool.measureLink(arguments.getFirst(), port.get()).csvValues());
        }
        return 0;
    }

    private static Optional<Integer> port(String text) {
        try {
            int port = Integer.parseInt(text);
            return port >= LOWEST_PORT && port <= HIGHEST_PORT ? Optional.of(port) : Optional.empty();
        } catch (NumberFormatException notANumber) {
            return Optional.empty();
        }
    }
}
