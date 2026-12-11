package org.ulpgc.tarantino.frontend.adapters;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DistributionDirectoryTest {

    @TempDir
    Path runtime;

    @Test
    void startsTheSameServiceWithItsOptionsAndArguments() {
        assertEquals(List.of(runtime.resolve("bin/java").toString(), "-Dtarantino.distribution=/opt/qt/lib/app", "-cp", "/opt/qt/lib/app/front-end.jar",
                        "org.ulpgc.tarantino.frontend.DesktopMain", "builds", "fill-cache"),
                DistributionDirectory.command(runtime, List.of("-Dtarantino.distribution=/opt/qt/lib/app"), "/opt/qt/lib/app/front-end.jar",
                        "org.ulpgc.tarantino.frontend.DesktopMain", List.of("builds", "fill-cache"), false));
    }

    @Test
    void opensNoConsoleOnWindowsWhenTheRuntimeHasJavaw() throws Exception {
        Files.createDirectories(runtime.resolve("bin"));
        assertEquals(runtime.resolve("bin/java.exe").toString(), DistributionDirectory.command(runtime, List.of(), "a.jar", "Main", List.of(), true).getFirst());
        Files.writeString(runtime.resolve("bin/javaw.exe"), "");
        assertEquals(runtime.resolve("bin/javaw.exe").toString(), DistributionDirectory.command(runtime, List.of(), "a.jar", "Main", List.of(), true).getFirst());
    }
}
