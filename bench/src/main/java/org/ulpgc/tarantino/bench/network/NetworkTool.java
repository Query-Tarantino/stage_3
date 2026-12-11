package org.ulpgc.tarantino.bench.network;

import org.ulpgc.tarantino.common.config.ToolEnvironment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.manifest.CommandRunner;
import org.ulpgc.tarantino.bench.manifest.ProcessCommandRunner;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * {@code bench network <run dir>}, the session's {@code lab-network} run of SPEC §9, and the two ends of one measure it
 * starts on each ordered pair of the session's computers: {@code bench network-server <port>} and
 * {@code bench network-client <host> <port>}, which prints its measure on standard output as
 * {@code rtt_p50_us,rtt_p99_us,throughput_mib_s}. The operator machine is the computer {@code bench network} runs on,
 * at its address on the route to the first node; the nodes are those of {@code cluster/inventory.env}, and each end
 * runs there in the {@code tarantino-bench} image of the checked-out commit.
 */
public final class NetworkTool {

    private static final Logger LOGGER = LoggerFactory.getLogger(NetworkTool.class);
    private static final int DONE = 0;
    private static final int FAILED = 1;
    private static final int WRONG_USAGE = 2;
    private static final int PORT = 7099;
    private static final String OPERATOR = "operator";
    private static final String BENCH_IMAGE = "querytarantino/tarantino-bench:";
    private static final List<String> FULL_COMMIT = List.of("git", "rev-parse", "HEAD");
    private static final int DISCARD_PORT = 9;
    private static final int LOWEST_PORT = 1;
    private static final int HIGHEST_PORT = 65_535;

    private NetworkTool() {
    }

    public static int survey(List<String> args) {
        if (args.size() != 1) {
            LOGGER.error("Usage: bench network <run dir>");
            return WRONG_USAGE;
        }
        try {
            List<SessionInventory.Node> nodes = SessionInventory.read(SessionInventory.FILE, ToolEnvironment.current()).nodes();
            int failed = new NetworkSurvey(computers(nodes), PORT).writeInto(Path.of(args.getFirst()));
            LOGGER.info("Measured the network of {} computers, {} pairs failed", nodes.size() + 1, failed);
            return failed == 0 ? DONE : FAILED;
        } catch (IOException | RuntimeException e) {
            LOGGER.error("Could not measure the network of the session: {}", e.getMessage());
            return FAILED;
        }
    }

    public static int serve(List<String> args) {
        Optional<Integer> port = args.size() == 1 ? port(args.getFirst()) : Optional.empty();
        if (port.isEmpty()) {
            LOGGER.error("Usage: bench network-server <port>");
            return WRONG_USAGE;
        }
        try {
            serveOneClient(port.get());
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
            System.out.println(measureLink(args.getFirst(), port.get()).csvValues());
            return DONE;
        } catch (IOException e) {
            LOGGER.error("Could not measure the link to {}:{}: {}", args.getFirst(), port.get(), e.getMessage());
            return FAILED;
        }
    }

    private static List<Computer> computers(List<SessionInventory.Node> nodes) throws IOException {
        if (nodes.isEmpty()) {
            throw new IllegalArgumentException(SessionInventory.FILE + " lists no node");
        }
        Computer operator = new LocalComputer(OPERATOR, addressOnTheRouteTo(nodes.getFirst().address()), NetworkProbe.SPEC);
        return Stream.concat(Stream.of(operator), nodeComputers(nodes).stream()).toList();
    }

    private static List<Computer> nodeComputers(List<SessionInventory.Node> nodes) {
        Optional<LabNodes> labNodes = LabNodes.bound();
        if (labNodes.isPresent()) {
            return nodes.stream().map(node -> labNodes.get().endpoint(node.name(), node.address())).toList();
        }
        CommandRunner runner = new ProcessCommandRunner();
        String image = BENCH_IMAGE + runner.output(FULL_COMMIT).strip();
        return nodes.stream().<Computer>map(node -> new SshComputer(node.name(), node.address(), node.sshDestination(), image, runner)).toList();
    }

    /** {@code bench network-server <port>} without its process: serves one client on that port, and returns. */
    public static void serveOneClient(int port) throws IOException {
        try (ServerSocket listening = new ServerSocket(port)) {
            new NetworkServer(NetworkProbe.SPEC).serveOneClient(listening);
        }
    }

    /** {@code bench network-client <host> <port>} without its process. */
    public static LinkMeasure measureLink(String host, int port) throws IOException {
        return new NetworkClient(NetworkProbe.SPEC).measure(host, port);
    }

    /** The address this computer sends from to reach {@code address}; a connected UDP socket sends nothing. */
    static String addressOnTheRouteTo(String address) throws IOException {
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.connect(InetAddress.getByName(address), DISCARD_PORT);
            return socket.getLocalAddress().getHostAddress();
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
