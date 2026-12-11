package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.ulpgc.tarantino.bench.manifest.ManifestTool;
import org.ulpgc.tarantino.bench.network.LabNodes;
import org.ulpgc.tarantino.common.config.ToolEnvironment;
import org.ulpgc.tarantino.devops.integrationtest.ports.RunRecords;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** {@code bench manifest} in this JVM, from the bench jar, with the process's environment under the job's (SPEC §14.2). */
public final class BenchRunRecords implements RunRecords {

    private static final int NO_CLIENTS = 0;

    private final Optional<LabNodes> nodes;

    /** With no nodes of a group: the development stack's runs. */
    public BenchRunRecords() {
        this.nodes = Optional.empty();
    }

    public BenchRunRecords(LabNodes nodes) {
        this.nodes = Optional.of(nodes);
    }

    @Override
    public String open(Path runs, String experiment, List<String> command, Map<String, String> environment) {
        return LabScope.with(nodes, () -> ToolEnvironment.with(withProcess(environment), () -> ManifestTool.open(runs, experiment, NO_CLIENTS, command, environment)));
    }

    @Override
    public void close(Path runDirectory, Map<String, String> environment) {
        LabScope.with(nodes, () -> ToolEnvironment.with(withProcess(environment), () -> {
            ManifestTool.close(runDirectory);
            return runDirectory;
        }));
    }

    private static Map<String, String> withProcess(Map<String, String> environment) {
        Map<String, String> merged = new HashMap<>(System.getenv());
        merged.putAll(environment);
        return merged;
    }
}
