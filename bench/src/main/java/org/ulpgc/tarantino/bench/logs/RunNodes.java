package org.ulpgc.tarantino.bench.logs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.manifest.ClockOffset;
import org.ulpgc.tarantino.bench.manifest.Manifest;
import org.ulpgc.tarantino.bench.manifest.NodeManifest;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The nodes of a run as its {@code manifest.json} records them (SPEC §9): each one's address, and the offset that moves
 * an instant of its clock onto the operator machine's. The offset is the one measured at the start of the run, the one
 * at the end only if the start one is missing, and none if both are; it is never interpolated.
 */
public final class RunNodes {

    private static final Logger LOGGER = LoggerFactory.getLogger(RunNodes.class);
    private static final double NANOS_PER_MILLI = 1_000_000.0;

    private final Map<String, NodeManifest> nodes;

    private RunNodes(Map<String, NodeManifest> nodes) {
        this.nodes = nodes;
    }

    public static RunNodes of(Path runDirectory) {
        if (!Files.isRegularFile(runDirectory.resolve(Manifest.FILE_NAME))) {
            LOGGER.warn("{} has no {}: no node addresses and no clock offsets", runDirectory, Manifest.FILE_NAME);
            return new RunNodes(Map.of());
        }
        List<NodeManifest> listed = Optional.ofNullable(Manifest.readFrom(runDirectory).nodes()).orElse(List.of());
        return new RunNodes(listed.stream().collect(Collectors.toMap(NodeManifest::name, Function.identity())));
    }

    public Optional<String> address(String node) {
        return Optional.ofNullable(nodes.get(node)).map(NodeManifest::address);
    }

    /** The value of {@code TARANTINO_*} variable {@code name} in the first process of a node that sets it. */
    public Optional<String> processVariable(String name) {
        return nodes.values().stream()
                .flatMap(node -> Optional.ofNullable(node.processes()).orElse(Map.of()).values().stream())
                .flatMap(process -> Optional.ofNullable(process.tarantinoVariables()).map(variables -> variables.get(name)).stream())
                .findFirst();
    }

    /** {@code at}, read on {@code node}'s clock, on the operator machine's clock. */
    public Instant onOperator(String node, Instant at) {
        Optional<ClockOffset> offset = Optional.ofNullable(nodes.get(node))
                .flatMap(manifest -> Optional.ofNullable(manifest.clockOffsetAtStart()).or(() -> Optional.ofNullable(manifest.clockOffsetAtEnd())));
        if (offset.isEmpty()) {
            LOGGER.warn("No clock offset of {}: its instants are taken as the operator machine's", node);
            return at;
        }
        return at.minus(Duration.ofNanos(Math.round(offset.get().offsetMs() * NANOS_PER_MILLI)));
    }
}
