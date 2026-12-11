package org.ulpgc.tarantino.devops.delivery.adapters.operations;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.distribution.DistributionManifest;
import org.ulpgc.tarantino.devops.core.adapters.Distribution;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StageOperationTest {

    private static final String COMMIT = "0123456789abcdef0123456789abcdef01234567";

    @TempDir
    Path root;

    private final List<String> printed = new ArrayList<>();

    @Test
    void stagesTheCloneAtItsCommitOnceAndRefusesWhatItCannotPack() throws Exception {
        Files.createDirectories(root.resolve("cluster"));
        Files.createDirectories(root.resolve("workload"));
        Path jar = Files.writeString(root.resolve("desktop.jar"), "jar");
        Distribution clone = new Distribution(root, (command, directory, environment, timeout, lines) -> {
            lines.accept(COMMIT);
            return 0;
        });
        Clock clock = Clock.fixed(Instant.parse("2026-12-11T10:00:00Z"), ZoneOffset.UTC);
        StageOperation stage = new StageOperation(clone, () -> Optional.of(jar), clock);

        assertEquals(0, stage.run(List.of("target/input", "3.12.0"), output()));
        assertEquals(COMMIT, DistributionManifest.in(root.resolve("target/input")).orElseThrow().commit());
        assertEquals(1, stage.run(List.of("target/input", "3.12.0"), output()));
        assertEquals(2, stage.run(List.of("target/other", "3.12"), output()));
        assertEquals(1, new StageOperation(clone, Optional::empty, clock).run(List.of("target/other", "3.12.0"), output()));
        assertEquals(1, new StageOperation(new Distribution(root.resolve("target/input"), null), () -> Optional.of(jar), clock)
                .run(List.of("again", "3.12.0"), output()));
    }

    private OperationOutput output() {
        return new OperationOutput() {
            @Override
            public void line(String text) {
                printed.add(text);
            }

            @Override
            public void run(String runId) {
            }
        };
    }
}
