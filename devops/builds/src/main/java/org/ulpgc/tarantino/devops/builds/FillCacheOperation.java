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
    private final Map<String, String> environment;

    public FillCacheOperation(Path distribution, Map<String, String> environment) {
        this.distribution = distribution;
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
        Path benchmarks = Path.of(environment.getOrDefault("TARANTINO_BENCHMARKS", distribution.resolve("benchmarks").toString()));
        try {
            CacheFill.fill(candidates, benchmarks,
                    integer("TARANTINO_CACHE_BOOKS", 2800), integer("TARANTINO_CACHE_PARALLEL", 16),
                    environment.getOrDefault("TARANTINO_CACHE_SOURCE", "rsync"), output::line);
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
