package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.core.adapters.Distribution;
import org.ulpgc.tarantino.devops.core.ports.ProcessRunner;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GitSessionRunsTest {

    @TempDir
    Path root;

    @TempDir
    Path home;

    private final List<String> commands = new ArrayList<>();

    @Test
    void archivesEveryRunAndCommitsThemOnTheSessionsBranchThroughASeparateIndex() throws IOException {
        Path run = Files.createDirectories(root.resolve("benchmarks/runs/20261211-083005-lab-network-3f2a9c1"));
        Files.writeString(run.resolve("manifest.json"), "{}");
        ProcessRunner git = (command, directory, environment, timeout, lines) -> {
            commands.add(String.join(" ", command) + (environment.containsKey("GIT_INDEX_FILE") ? " (separate index)" : ""));
            lines.accept(command.get(1).equals("rev-parse") ? "3f2a9c1d00000000000000000000000000000000" : "0123abcd");
            return 0;
        };
        GitSessionRuns runs = new GitSessionRuns(new Distribution(root, git), git, home);

        Path archive = runs.archive("20261211-083000");
        runs.branch("20261211-083000", "Ana", "ana@example.org", line -> { });

        try (ZipFile zip = new ZipFile(archive.toFile())) {
            assertEquals(List.of("benchmarks/runs/20261211-083005-lab-network-3f2a9c1/manifest.json"), zip.stream().map(entry -> entry.getName()).toList());
        }
        assertEquals(List.of("git read-tree HEAD (separate index)", "git add -- benchmarks/runs (separate index)", "git write-tree (separate index)",
                "git commit-tree 0123abcd -p HEAD -m Add the runs of session 20261211-083000", "git branch --force runs/20261211-083000 0123abcd",
                "git push origin runs/20261211-083000"), commands);
        assertTrue(Files.notExists(home.resolve("runs-20261211-083000.index")));
    }
}
