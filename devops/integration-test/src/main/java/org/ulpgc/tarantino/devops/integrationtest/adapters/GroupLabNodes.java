package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.ulpgc.tarantino.bench.network.Computer;
import org.ulpgc.tarantino.bench.network.LabNodes;
import org.ulpgc.tarantino.bench.network.LinkMeasure;
import org.ulpgc.tarantino.common.config.NodeRequests;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.adapters.operations.NetworkEndOperation;
import org.ulpgc.tarantino.devops.integrationtest.ports.GroupDeployment;
import org.ulpgc.tarantino.devops.integrationtest.ports.NodeJob;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

/** The group's node seats as {@code bench} and {@code checks} reach them in this JVM: their node operations, never SSH (SPEC §14.7). */
public final class GroupLabNodes implements LabNodes, NodeRequests {

    static final String NODE_FACTS = "deployment.node-facts";
    static final String NODE_GET = "monitor.node-get";
    private static final Duration SERVER_END = Duration.ofSeconds(60);

    private final GroupDeployment group;

    public GroupLabNodes(GroupDeployment group) {
        this.group = group;
    }

    @Override
    public String facts(String node) {
        return lastLine(node, NODE_FACTS, List.of()).filter(line -> line.startsWith("{"))
                .orElseThrow(() -> new IllegalStateException(node + " did not describe itself with " + NODE_FACTS));
    }

    @Override
    public String getInside(String node, String process, String url) throws IOException {
        Lines lines = new Lines();
        try {
            if (group.onNodes(List.of(node), NODE_GET, List.of(process, url), lines) != 0) {
                throw new IOException(process + " on " + node + " did not answer " + url);
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IOException("Stopped while asking " + process + " on " + node, stopped);
        }
        return lines.printed.stream().map(line -> line.replace("\r", "")).collect(Collectors.joining("\n"));
    }

    @Override
    public Computer endpoint(String node, String address) {
        return new Computer() {
            @Override
            public String name() {
                return node;
            }

            @Override
            public String address() {
                return address;
            }

            @Override
            public ServerRun serve(int port) {
                return new NodeServer(group.startOnNode(node, NetworkEndOperation.SERVER, List.of(String.valueOf(port)), Lines.QUIET), port);
            }

            @Override
            public LinkMeasure measure(String host, int port) throws IOException {
                String measured = lastLine(node, NetworkEndOperation.CLIENT, List.of(host, String.valueOf(port)))
                        .orElseThrow(() -> new IOException(node + " measured no link to " + host + ":" + port));
                return LinkMeasure.parse(measured);
            }
        };
    }

    private Optional<String> lastLine(String node, String operation, List<String> arguments) {
        Lines lines = new Lines();
        try {
            if (group.onNodes(List.of(node), operation, arguments, lines) != 0) {
                return Optional.empty();
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
        return lines.printed.stream().map(String::strip).filter(line -> !line.isEmpty()).reduce((first, second) -> second);
    }

    private record NodeServer(NodeJob job, int port) implements Computer.ServerRun {

        @Override
        public void awaitEnd() {
            try {
                if (!job.awaitEnd(SERVER_END)) {
                    job.stop();
                }
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                job.stop();
            }
        }

        @Override
        public void close() {
            job.stop();
        }
    }

    private static final class Lines implements OperationOutput {

        static final Lines QUIET = new Lines();

        private final List<String> printed = new CopyOnWriteArrayList<>();

        @Override
        public void line(String text) {
            printed.add(text);
        }

        @Override
        public void run(String runId) {
        }
    }
}
