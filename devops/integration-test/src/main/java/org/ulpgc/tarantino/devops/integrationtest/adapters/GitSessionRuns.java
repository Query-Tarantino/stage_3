package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.ulpgc.tarantino.devops.core.adapters.Distribution;
import org.ulpgc.tarantino.devops.core.ports.ProcessRunner;
import org.ulpgc.tarantino.devops.integrationtest.ports.SessionRuns;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * The runs of a session in {@code TARANTINO_HOME/runs-<session_id>.zip} and, from a clone, committed on
 * {@code runs/<session_id>} through a separate index, so the checkout's branch, index and files stay as they are.
 */
public final class GitSessionRuns implements SessionRuns {

    private static final String RUNS = "benchmarks/runs";
    private static final Duration GIT_TIMEOUT = Duration.ofMinutes(5);
    private static final String INDEX = "GIT_INDEX_FILE";

    private final Distribution distribution;
    private final ProcessRunner processes;
    private final Path home;

    public GitSessionRuns(Distribution distribution, ProcessRunner processes, Path home) {
        this.distribution = distribution;
        this.processes = processes;
        this.home = home;
    }

    @Override
    public Path archive(String sessionId) {
        Path runs = distribution.root().resolve(RUNS);
        Path archive = home.resolve("runs-" + sessionId + ".zip");
        try (OutputStream file = Files.newOutputStream(archive); ZipOutputStream zip = new ZipOutputStream(file);
             Stream<Path> files = Files.isDirectory(runs) ? Files.walk(runs) : Stream.empty()) {
            for (Path run : files.filter(Files::isRegularFile).sorted().toList()) {
                zip.putNextEntry(new ZipEntry(distribution.root().relativize(run).toString().replace('\\', '/')));
                Files.copy(run, zip);
                zip.closeEntry();
            }
        } catch (IOException unwritable) {
            throw new UncheckedIOException(unwritable);
        }
        return archive;
    }

    @Override
    public Optional<String> branch(String sessionId, String name, String email, Consumer<String> lines) {
        if (distribution.manifest().isPresent()) {
            return Optional.empty();
        }
        String branch = "runs/" + sessionId;
        Path index = home.resolve("runs-" + sessionId + ".index");
        Map<String, String> separateIndex = Map.of(INDEX, index.toString());
        try {
            git(separateIndex, lines, "read-tree", "HEAD");
            git(separateIndex, lines, "add", "--", RUNS);
            String tree = output(separateIndex, "write-tree");
            Map<String, String> author = Map.of("GIT_AUTHOR_NAME", name, "GIT_AUTHOR_EMAIL", email, "GIT_COMMITTER_NAME", name, "GIT_COMMITTER_EMAIL", email);
            String commit = output(author, "commit-tree", tree, "-p", "HEAD", "-m", "Add the runs of session " + sessionId);
            git(Map.of(), lines, "branch", "--force", branch, commit);
        } finally {
            deleteQuietly(index);
        }
        int pushed = processes.run(List.of("git", "push", "origin", branch), distribution.root(), Map.of("GIT_TERMINAL_PROMPT", "0"), GIT_TIMEOUT, lines);
        lines.accept(pushed == 0 ? "Pushed " + branch + ": open a pull request from it to dev"
                : "Could not push " + branch + ": push it with git push origin " + branch + ", then open a pull request from it to dev");
        return Optional.of(branch);
    }

    private void git(Map<String, String> environment, Consumer<String> lines, String... arguments) {
        int exit = processes.run(Stream.concat(Stream.of("git"), Stream.of(arguments)).toList(), distribution.root(), environment, GIT_TIMEOUT, lines);
        if (exit != 0) {
            throw new IllegalStateException("git " + String.join(" ", arguments) + " failed with exit code " + exit);
        }
    }

    private String output(Map<String, String> environment, String... arguments) {
        List<String> printed = new ArrayList<>();
        git(environment, printed::add, arguments);
        return printed.getLast().strip();
    }

    private static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException locked) {
            file.toFile().deleteOnExit();
        }
    }
}
