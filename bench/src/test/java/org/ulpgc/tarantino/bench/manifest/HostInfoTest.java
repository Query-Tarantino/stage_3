package org.ulpgc.tarantino.bench.manifest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HostInfoTest {

    @TempDir
    Path runsDirectory;

    @Test
    void describesThisHost() {
        HostInfo host = HostInfo.of(new ProcessCommandRunner(), runsDirectory);

        assertFalse(host.cpu().isBlank());
        assertEquals(Runtime.getRuntime().availableProcessors(), host.cores());
        assertTrue(host.memoryBytes() > 0);
        assertTrue(host.diskBytes() >= host.freeDiskBytes() && host.freeDiskBytes() > 0);
        assertTrue(host.operatingSystem().startsWith(System.getProperty("os.name")));
    }

    @Test
    void describesANodeFromWhatItPrintsOverSsh() {
        String printed = """
                 Intel(R) Core(TM) i7-8700 CPU @ 3.20GHz
                12
                16084984
                  502468108288 401227632640
                Ubuntu 24.04.2 LTS 6.8.0-51-generic x86_64
                """;

        HostInfo node = HostInfo.ofNode(command -> command.equals(HostInfo.NODE_HARDWARE) ? printed : "");

        assertEquals(new HostInfo("Intel(R) Core(TM) i7-8700 CPU @ 3.20GHz", 12, 16_084_984L * 1024, 502_468_108_288L,
                401_227_632_640L, "Ubuntu 24.04.2 LTS 6.8.0-51-generic x86_64"), node);
    }

    @Test
    void refusesANodeThatDescribedOnlyPartOfItsHardware() {
        assertThrows(IllegalStateException.class, () -> HostInfo.ofNode(command -> "Intel(R) Core(TM) i7-8700\n12\n"));
    }
}
