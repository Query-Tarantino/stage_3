package org.ulpgc.tarantino.devops.builds;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** {@code builds.fill-cache}: prepare benchmark books and their local mirror in Java. */
public final class FillCacheOperation implements Operation {

    public static final OperationName NAME = OperationName.parse("builds.fill-cache");
    private final Path distribution;
    private final Path defaultBenchmarks;
    private final Map<String, String> environment;

    public FillCacheOperation(Path distribution, Path defaultBenchmarks, Map<String, String> environment) {
        this.distribution = distribution;
        this.defaultBenchmarks = defaultBenchmarks;
        this.environment = Map.copyOf(environment);
    }

    @Override public OperationName name() { return NAME; }
    @Override public String usage() { return NAME + " (uses TARANTINO_CACHE_BOOKS and TARANTINO_CACHE_PARALLEL)"; }

    @Override
    public int run(List<String> arguments, OperationOutput output) {
        if (!arguments.isEmpty()) {
            output.line("Usage: " + usage());
            return 2;
        }
        Path workload = Path.of(environment.getOrDefault("TARANTINO_WORKLOAD", distribution.resolve("workload").toString()));
        Path candidates = Path.of(environment.getOrDefault("TARANTINO_CACHE_CANDIDATES", workload.resolve("book_ids.txt").toString()));
        Path checksums = workload.resolve("corpus.sha256");
        Path benchmarks = Path.of(environment.getOrDefault("TARANTINO_BENCHMARKS", defaultBenchmarks.toString()));
        try {
            CacheFill.fill(candidates, benchmarks,
                    integer("TARANTINO_CACHE_BOOKS", 2800), integer("TARANTINO_CACHE_PARALLEL", 16),
                    environment.getOrDefault("TARANTINO_CACHE_SOURCE", "rsync"),
                    environment.getOrDefault("TARANTINO_CACHE_URL_TEMPLATE", CacheFill.DEFAULT_MIRROR_URL_TEMPLATE),
                    java.nio.file.Files.isRegularFile(checksums) ? checksums : null,
                    environment.getOrDefault("TARANTINO_CORPUS_PINNED_URL_TEMPLATE", CacheFill.DEFAULT_PINNED_CORPUS_URL_TEMPLATE), output::line);
            return 0;
        } catch (Exception failure) {
            output.line(failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage());
            return 1;
        }
    }

    private int integer(String name, int fallback) {
        String value = environment.get(name);
        return value == null || value.isBlank() ? fallback : Integer.parseInt(value);
    }
}
