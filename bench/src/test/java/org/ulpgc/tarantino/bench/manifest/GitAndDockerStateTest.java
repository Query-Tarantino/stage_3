package org.ulpgc.tarantino.bench.manifest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.distribution.DistributionManifest;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GitAndDockerStateTest {

    @Test
    void readsTheShortCommitTheBranchAndACleanTreeWhenNothingChanged() {
        CommandRunner runner = answering(Map.of(GitState.SHORT_COMMIT, "3f2a9c1\n", GitState.CHANGED_FILES, "",
                GitState.BRANCH, "arch-testing\n"));

        assertEquals(new GitState("3f2a9c1", true, "arch-testing"), GitState.of(runner));
    }

    @Test
    void readsAPackageFromItsManifestAndCallsItDirtyOnceAFileChanges(@TempDir Path root) throws IOException {
        Path timing = Files.writeString(root.resolve("timing.env"), "TARANTINO_LEASE_SECONDS=30\n");
        Files.writeString(root.resolve(DistributionManifest.FILE), TarantinoJson.write(new DistributionManifest("1.2",
                "0123456789abcdef0123456789abcdef01234567", Instant.parse("2026-12-10T12:00:00Z"), Map.of("timing.env", DistributionManifest.sha256(timing)))));
        CommandRunner noGit = answering(Map.of());

        GitState intact = GitState.of(noGit, root);
        Files.writeString(timing, "TARANTINO_LEASE_SECONDS=31\n");

        assertEquals(new GitState("0123456", true, "package-1.2"), intact);
        assertFalse(GitState.of(noGit, root).clean());
    }

    @Test
    void readsADirtyTreeWhenAFileChanged() {
        CommandRunner runner = answering(Map.of(GitState.SHORT_COMMIT, "3f2a9c1\n", GitState.CHANGED_FILES, " M SPEC.md\n",
                GitState.BRANCH, "dev\n"));

        assertEquals(new GitState("3f2a9c1", false, "dev"), GitState.of(runner));
    }

    @Test
    void leavesTheRunsOutOfTheChangedFilesButNotAnyOtherUntrackedFile(@TempDir Path repository) throws IOException {
        CommandRunner git = inRepository(repository);
        git.output(List.of("git", "init"));
        Path run = Files.createDirectories(repository.resolve("benchmarks/runs/20261031-134354-ingest-throughput-d403115"));
        Files.writeString(run.resolve("manifest.json"), "{}");

        boolean cleanWithARun = git.output(GitState.CHANGED_FILES).isBlank();
        Files.writeString(repository.resolve("Untracked.java"), "");

        assertTrue(cleanWithARun);
        assertFalse(git.output(GitState.CHANGED_FILES).isBlank());
    }

    @Test
    void readsTheVersionAndResourcesOfDocker() {
        String info = """
                {"ServerVersion":"28.3.2","OperatingSystem":"Docker Desktop","NCPU":8,"MemTotal":8222093312,"Containers":9}
                """;

        DockerState docker = DockerState.of(answering(Map.of(DockerState.INFO, info)));

        assertEquals(new DockerState("28.3.2", "Docker Desktop", 8, 8_222_093_312L, false), docker);
    }

    @Test
    void tellsADockerThatRunsRootless() {
        String info = """
                {"ServerVersion":"28.3.2","OperatingSystem":"Ubuntu 24.04.2 LTS","NCPU":8,"MemTotal":16471023616,
                 "SecurityOptions":["name=seccomp,profile=builtin","name=rootless","name=cgroupns"]}
                """;

        assertTrue(DockerState.of(answering(Map.of(DockerState.INFO, info))).rootless());
    }

    static CommandRunner answering(Map<List<String>, String> outputs) {
        return outputs::get;
    }

    private static CommandRunner inRepository(Path repository) {
        CommandRunner processes = new ProcessCommandRunner();
        return command -> processes.output(Stream.of(List.of(command.getFirst(), "-C", repository.toString()), command.subList(1, command.size()))
                .flatMap(List::stream).toList());
    }
}
