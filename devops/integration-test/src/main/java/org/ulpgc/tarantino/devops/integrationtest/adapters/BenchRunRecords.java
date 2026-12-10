package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.ulpgc.tarantino.bench.manifest.ManifestTool;
import org.ulpgc.tarantino.devops.integrationtest.ports.RunRecords;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** {@code bench manifest} in this JVM, from the bench jar (SPEC §14.2). */
public final class BenchRunRecords implements RunRecords {

    private static final int NO_CLIENTS = 0;

    @Override
    public String open(Path runs, String experiment, List<String> command, Map<String, String> variables) {
        return ManifestTool.open(runs, experiment, NO_CLIENTS, command, variables);
    }

    @Override
    public void close(Path runDirectory) {
        ManifestTool.close(runDirectory);
    }
}
