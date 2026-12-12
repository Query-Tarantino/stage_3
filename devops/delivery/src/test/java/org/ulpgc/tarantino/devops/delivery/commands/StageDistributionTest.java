package org.ulpgc.tarantino.devops.delivery.commands;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.distribution.DistributionManifest;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class StageDistributionTest {

    private static final String COMMIT = "0123456789abcdef0123456789abcdef01234567";

    @TempDir
    Path root;

    @Test
    void stagesRuntimeInputsAndLeavesMachineSpecificFilesAndTeamNotesOut() throws Exception {
        Path clone = root.resolve("clone");
        write(clone.resolve("cluster/timing.env"), "PEER_TIMEOUT=5\n");
        write(clone.resolve("cluster/inventory.env"), "TARANTINO_NODES=n1\n");
        write(clone.resolve("cluster/gateway/CLAUDE.md"), "team notes");
        write(clone.resolve("workload/queries.txt"), "whale\n");
        Path jar = write(root.resolve("front-end.jar"), "jar");
        Path output = root.resolve("input");

        DistributionManifest manifest = new StageDistribution(clone)
                .stage(jar, output, "3.7.0", COMMIT, Instant.parse("2026-12-11T10:00:00Z"));

        assertEquals(List.of("cluster/timing.env", "front-end.jar", "workload/queries.txt"),
                manifest.files().keySet().stream().sorted().toList());
        assertEquals(manifest, DistributionManifest.in(output).orElseThrow());
        assertEquals(List.of(), manifest.changedFiles(output));
        assertFalse(Files.exists(output.resolve("cluster/inventory.env")));
        assertFalse(Files.exists(output.resolve("cluster/gateway/CLAUDE.md")));
    }

    private static Path write(Path file, String text) throws Exception {
        Files.createDirectories(file.getParent());
        return Files.writeString(file, text);
    }
}
