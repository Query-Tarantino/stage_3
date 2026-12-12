package org.ulpgc.tarantino.bench.manifest;

import org.ulpgc.tarantino.common.distribution.DistributionManifest;

import java.nio.file.Path;
import java.util.List;

/**
 * The commit a run measures, whether the tree was clean and its branch (SPEC §9). The runs in {@code benchmarks/runs/} are what
 * the experiments write, not what they measure, so a run not yet committed leaves the tree clean.
 */
public record GitState(String commit, boolean clean, String branch) {

    static final String RUNS_PATHSPEC = ":(top,exclude)benchmarks/runs";
    static final List<String> SHORT_COMMIT = List.of("git", "rev-parse", "--short", "HEAD");
    static final List<String> CHANGED_FILES = List.of("git", "status", "--porcelain", "--", RUNS_PATHSPEC);
    static final List<String> BRANCH = List.of("git", "rev-parse", "--abbrev-ref", "HEAD");

    static final int SHORT_COMMIT_LENGTH = 7;
    static final String PACKAGE_BRANCH = "package-";

    /** The state of the working directory: a package by its {@code distribution.json}, a clone by git (SPEC §14.8). */
    public static GitState of(CommandRunner runner) {
        return of(runner, Path.of("").toAbsolutePath());
    }

    static GitState of(CommandRunner runner, Path root) {
        return DistributionManifest.in(root).map(packaged -> new GitState(packaged.commit().substring(0, SHORT_COMMIT_LENGTH),
                packaged.changedFiles(root).isEmpty(), PACKAGE_BRANCH + packaged.version())).orElseGet(() -> ofClone(runner));
    }

    private static GitState ofClone(CommandRunner runner) {
        return new GitState(runner.output(SHORT_COMMIT).strip(), runner.output(CHANGED_FILES).isBlank(),
                runner.output(BRANCH).strip());
    }
}
