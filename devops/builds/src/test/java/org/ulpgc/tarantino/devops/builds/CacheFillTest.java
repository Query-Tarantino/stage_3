package org.ulpgc.tarantino.devops.builds;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CacheFillTest {

    @TempDir
    Path temporary;

    @Test
    void rejectsUnknownSourcesWithTheSupportedChoices() {
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> CacheFill.fill(temporary.resolve("missing.txt"), temporary.resolve("benchmarks"), 1, 1, "ftp", ignored -> { }));

        assertTrue(failure.getMessage().contains("expected rsync or http"));
    }

    @Test
    void refusesToExhaustCandidatesBeforeMakingRequests() throws Exception {
        Path candidates = temporary.resolve("ids.txt");
        Files.writeString(candidates, "1\n");

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> CacheFill.fill(candidates, temporary.resolve("benchmarks"), 2, 1, "http", ignored -> { }));

        assertTrue(failure.getMessage().contains("fewer than 2 candidate books"));
    }
}
