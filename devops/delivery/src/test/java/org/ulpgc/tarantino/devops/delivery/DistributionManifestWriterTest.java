package org.ulpgc.tarantino.devops.delivery;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.distribution.DistributionManifest;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DistributionManifestWriterTest {

    @TempDir
    Path temporary;

    @Test
    void writesChecksumsForPackageFilesAndExcludesTheRuntime() throws Exception {
        Path app = Files.createDirectories(temporary.resolve("app"));
        Files.writeString(app.resolve("front-end.jar"), "application");
        Path runtime = Files.createDirectories(app.resolve("runtime/lib"));
        Files.writeString(runtime.resolve("modules"), "jre");
        Files.createDirectories(temporary.resolve("cluster"));
        Files.writeString(temporary.resolve("cluster/compose.yml"), "services: {}\n");

        Path manifest = DistributionManifestWriter.write(temporary, "3.4.0", "0123456789012345678901234567890123456789");
        DistributionManifest read = DistributionManifest.in(temporary).orElseThrow();

        assertEquals("3.4.0", read.version());
        assertEquals(DistributionManifest.sha256(app.resolve("front-end.jar")), read.files().get("app/front-end.jar"));
        assertTrue(read.files().containsKey("cluster/compose.yml"));
        assertTrue(!read.files().containsKey("app/runtime/lib/modules"));
        assertTrue(Files.isRegularFile(manifest));
    }
}
