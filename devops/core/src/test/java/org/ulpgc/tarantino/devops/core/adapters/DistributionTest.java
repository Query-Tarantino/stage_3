package org.ulpgc.tarantino.devops.core.adapters;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.distribution.DistributionManifest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DistributionTest {

    private static final String COMMIT = "0123456789abcdef0123456789abcdef01234567";

    @TempDir
    Path root;

    @Test
    void readsThePackagesCommitAndNamesEveryFileThatNoLongerHasItsDigest() throws IOException {
        Path deploy = Files.writeString(Files.createDirectories(root.resolve("cluster")).resolve("timing.env"), "TARANTINO_LEASE_SECONDS=15\n");
        Path workload = Files.writeString(root.resolve("queries.json"), "[]");
        AtomicFiles.writeJson(root.resolve(Distribution.MANIFEST), new DistributionManifest("1.0", COMMIT, Instant.parse("2026-12-10T12:00:00Z"),
                Map.of("cluster/timing.env", DistributionManifest.sha256(deploy), "queries.json", DistributionManifest.sha256(workload), "gone.txt", "00")));
        Files.writeString(deploy, "TARANTINO_LEASE_SECONDS=30\n");
        Distribution distribution = new Distribution(root, new SystemProcessRunner());

        assertEquals(COMMIT, distribution.commit());
        assertEquals(List.of("cluster/timing.env", "gone.txt"), distribution.changedFiles(distribution.manifest().orElseThrow()));
    }

    @Test
    void refusesAManifestWithAShortCommit() {
        assertThrows(IllegalArgumentException.class, () -> new DistributionManifest("1.0", "0123456", Instant.EPOCH, Map.of()));
    }
}
