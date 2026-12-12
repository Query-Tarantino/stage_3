package org.ulpgc.tarantino.devops.deployment.adapters;

import org.ulpgc.tarantino.common.distribution.DistributionManifest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.core.adapters.SystemProcessRunner;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DirectoryCorpusMirrorTest {

    @TempDir
    Path home;

    @Test
    void namesTheBooksThatDifferAndTheOnesNotListed() throws IOException {
        Path mirror = home.resolve("mirror");
        String intact = DistributionManifest.sha256(book(mirror, "11", "Alice"));
        book(mirror, "1342", "Pride, changed");
        book(mirror, "84", "Frankenstein");
        Path checksums = Files.writeString(home.resolve("corpus.sha256"), "11 " + intact + "\n1342 " + "0".repeat(64) + "\n");
        SystemProcessRunner processes = new SystemProcessRunner();
        DirectoryCorpusMirror corpus = new DirectoryCorpusMirror(mirror, checksums, "unused", new DockerNodeEngine(processes, home, home), processes);

        assertEquals(List.of("1 books differ from corpus.sha256 or are missing, such as: 1342",
                "1 books are in the mirror but not in corpus.sha256, such as: 84"), corpus.problems());
    }

    private static Path book(Path mirror, String bookId, String text) throws IOException {
        return Files.writeString(Files.createDirectories(mirror.resolve(bookId)).resolve("pg" + bookId + ".txt"), text);
    }
}
