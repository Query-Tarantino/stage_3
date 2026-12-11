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
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DistributionCheckoutTest {

    private static final String COMMIT = "3f2a9c1d00000000000000000000000000000000";

    @TempDir
    Path root;

    private final List<String> commands = new ArrayList<>();

    @Test
    void refusesACloneWhoseCommitIsNotOnDevOrWhoseTreeChanged() {
        ProcessRunner git = git(Map.of("merge-base", 1), List.of(" M services/query/Query.java"));

        assertEquals(List.of("3f2a9c1 is not on origin/dev", "git status shows changes outside benchmarks/runs"), checkout(git).refusals());
        assertTrue(commands.contains("git status --porcelain -- :(top,exclude)benchmarks/runs"), commands.toString());
    }

    @Test
    void sharesCodeWithACommitOfTheCloneThatChangedNothingTheClusterRuns() {
        assertTrue(checkout(git(Map.of(), List.of())).sharesCode("1a2b3c4"));
        assertEquals("git diff --quiet 1a2b3c4 HEAD -- common worker services cluster workload", commands.getLast());
        assertFalse(checkout(git(Map.of("diff", 1), List.of())).sharesCode("1a2b3c4"));
    }

    @Test
    void refusesAPackageWhoseFilesChangedAndSharesCodeOnlyWithItsOwnCommit() throws IOException {
        Files.writeString(root.resolve("distribution.json"), """
                {"version": "1.0", "commit": "%s", "built_at": "2026-12-11T10:00:00Z", "files": {"workload/queries.txt": "00"}}
                """.formatted(COMMIT));

        DistributionCheckout packaged = checkout(git(Map.of(), List.of()));

        assertEquals(List.of("the package's files changed: workload/queries.txt"), packaged.refusals());
        assertTrue(packaged.sharesCode("3f2a9c1"));
        assertFalse(packaged.sharesCode("1a2b3c4"));
        assertTrue(commands.isEmpty(), commands.toString());
    }

    private DistributionCheckout checkout(ProcessRunner git) {
        return new DistributionCheckout(new Distribution(root, git), git);
    }

    private ProcessRunner git(Map<String, Integer> failing, List<String> status) {
        return (command, directory, environment, timeout, lines) -> {
            commands.add(String.join(" ", command));
            if (command.get(1).equals("rev-parse")) {
                lines.accept(COMMIT);
            }
            if (command.get(1).equals("status")) {
                status.forEach(lines);
            }
            return failing.getOrDefault(command.get(1), 0);
        };
    }
}
