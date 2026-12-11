package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.ulpgc.tarantino.common.distribution.DistributionManifest;
import org.ulpgc.tarantino.devops.core.adapters.Distribution;
import org.ulpgc.tarantino.devops.core.ports.ProcessRunner;
import org.ulpgc.tarantino.devops.integrationtest.ports.Checkout;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * The checkout of the desktop service. A clone answers through git as {@code all.sh} asked it; a package by its
 * {@code distribution.json}, built only from {@code dev} and {@code main}, so its commit is on {@code origin/dev} and
 * it is clean while every file keeps its SHA-256 (SPEC §9, §14.1).
 */
public final class DistributionCheckout implements Checkout {

    private static final Duration GIT_TIMEOUT = Duration.ofSeconds(60);
    private static final List<String> SHARED_PATHS = List.of("common", "worker", "services", "cluster", "workload");
    private static final String RUNS = "benchmarks/runs";
    private static final int SHORT_COMMIT = 7;

    private final Distribution distribution;
    private final ProcessRunner processes;

    public DistributionCheckout(Distribution distribution, ProcessRunner processes) {
        this.distribution = distribution;
        this.processes = processes;
    }

    @Override
    public String commit() {
        return distribution.commit();
    }

    @Override
    public List<String> refusals() {
        Optional<DistributionManifest> manifest = distribution.manifest();
        if (manifest.isPresent()) {
            List<String> changed = distribution.changedFiles(manifest.get());
            return changed.isEmpty() ? List.of() : List.of("the package's files changed: " + String.join(" ", changed));
        }
        List<String> refusals = new ArrayList<>();
        if (git("fetch", "-q", "origin", "dev") != 0 || git("merge-base", "--is-ancestor", "HEAD", "origin/dev") != 0) {
            refusals.add(commit().substring(0, SHORT_COMMIT) + " is not on origin/dev");
        }
        List<String> changes = new ArrayList<>();
        if (git(changes::add, "status", "--porcelain", "--", ":(top,exclude)" + RUNS) != 0 || !changes.isEmpty()) {
            refusals.add("git status shows changes outside " + RUNS);
        }
        return refusals;
    }

    @Override
    public boolean sharesCode(String otherCommit) {
        if (distribution.manifest().isPresent()) {
            return commit().startsWith(otherCommit);
        }
        return git("cat-file", "-e", otherCommit + "^{commit}") == 0
                && git(Stream.concat(Stream.of("diff", "--quiet", otherCommit, "HEAD", "--"), SHARED_PATHS.stream()).toArray(String[]::new)) == 0;
    }

    private int git(String... arguments) {
        return git(ignored -> {
        }, arguments);
    }

    private int git(Consumer<String> lines, String... arguments) {
        return processes.run(Stream.concat(Stream.of("git"), Stream.of(arguments)).toList(), distribution.root(), GIT_TIMEOUT, lines);
    }
}
