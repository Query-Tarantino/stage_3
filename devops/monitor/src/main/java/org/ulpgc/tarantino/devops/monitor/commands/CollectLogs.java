package org.ulpgc.tarantino.devops.monitor.commands;

import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;
import org.ulpgc.tarantino.devops.deployment.model.node.NodeAction;
import org.ulpgc.tarantino.devops.deployment.ports.NodeFleet;
import org.ulpgc.tarantino.devops.monitor.NodeLogs;

import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.GZIPOutputStream;

/**
 * The logs of every process of every node of the group into a run, as {@code cluster/collect.sh} copied them:
 * {@code logs[/<trial>]/<node>/<process>.log}, and the gateway's in {@code gateway[/<trial>]/<node>.log.gz} (SPEC §9).
 * A process that never ran on a node leaves no file.
 */
public final class CollectLogs {

    private static final String GATEWAY = "gateway";
    private static final String COMPRESSED = ".gz";
    private static final char NEW_LINE = '\n';
    private static final int SUCCEEDED = 0;
    private static final int FAILED = 1;

    private final NodeFleet fleet;

    public CollectLogs(NodeFleet fleet) {
        this.fleet = fleet;
    }

    public int collect(Group group, Path runDirectory, Optional<String> trial, OperationOutput output) throws InterruptedException {
        Path logs = within(runDirectory.resolve("logs"), trial);
        Path gateway = within(runDirectory.resolve(GATEWAY), trial);
        try (ExecutorService perNode = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Boolean>> nodes = group.nodes().stream()
                    .map(node -> perNode.submit(() -> collectNode(group, node, logs, gateway))).toList();
            boolean complete = true;
            for (Future<Boolean> node : nodes) {
                complete &= succeeded(node, output);
            }
            output.line(complete ? "Collected the logs of " + group.nodes().size() + " nodes into " + logs : "Some logs were not copied");
            return complete ? SUCCEEDED : FAILED;
        }
    }

    private boolean collectNode(Group group, Member node, Path logs, Path gateway) throws InterruptedException {
        String seat = node.seat().id();
        boolean complete = true;
        for (String process : NodeAction.PROCESSES) {
            List<String> lines = new ArrayList<>();
            String jobId = fleet.start(node, group.groupId(), NodeLogs.ACTION.name(), List.of(process));
            if (fleet.await(node, jobId, lines::add) != SUCCEEDED) {
                complete = false;
            } else if (!lines.isEmpty()) {
                write(lines, process.equals(GATEWAY) ? gateway.resolve(seat + ".log" + COMPRESSED) : logs.resolve(seat).resolve(process + ".log"));
            }
        }
        return complete;
    }

    private static boolean succeeded(Future<Boolean> node, OperationOutput output) throws InterruptedException {
        try {
            return node.get();
        } catch (ExecutionException failed) {
            output.line(failed.getCause().getMessage());
            return false;
        }
    }

    private static Path within(Path directory, Optional<String> trial) {
        return trial.map(directory::resolve).orElse(directory);
    }

    private static void write(List<String> lines, Path file) {
        try {
            Files.createDirectories(file.getParent());
            try (OutputStream out = file.toString().endsWith(COMPRESSED) ? new GZIPOutputStream(Files.newOutputStream(file)) : Files.newOutputStream(file);
                 Writer writer = new OutputStreamWriter(out, StandardCharsets.UTF_8)) {
                for (String line : lines) {
                    writer.write(line);
                    writer.write(NEW_LINE);
                }
            }
        } catch (IOException unwritable) {
            throw new UncheckedIOException(unwritable);
        }
    }
}
