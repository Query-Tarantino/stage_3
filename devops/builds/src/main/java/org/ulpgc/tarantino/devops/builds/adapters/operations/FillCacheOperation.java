package org.ulpgc.tarantino.devops.builds.adapters.operations;

import org.ulpgc.tarantino.devops.builds.commands.FillCache;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * {@code builds.fill-cache [--candidates <file>] [--books <n>|all] [--parallel <n>]}: the benchmark corpus in
 * {@code benchmarks/cache/} and {@code benchmarks/mirror/}, as {@code scripts/fill_cache.sh} left it (SPEC §9, §14.8).
 */
public final class FillCacheOperation implements Operation {

    public static final OperationName NAME = OperationName.parse("builds.fill-cache");
    static final String DEFAULT_CANDIDATES = "workload/book_ids.txt";
    static final int DEFAULT_BOOKS = 2800;
    static final int DEFAULT_PARALLEL = 16;
    private static final String ALL = "all";
    private static final int WRONG_USAGE = 2;

    private final FillCache cache;
    private final Path distribution;

    public FillCacheOperation(FillCache cache, Path distribution) {
        this.cache = cache;
        this.distribution = distribution;
    }

    @Override
    public OperationName name() {
        return NAME;
    }

    @Override
    public String usage() {
        return NAME + " [--candidates <file>] [--books <n>|all] [--parallel <n>]: the first downloadable books of the candidates, "
                + DEFAULT_BOOKS + " of " + DEFAULT_CANDIDATES + " by default, in benchmarks/cache and benchmarks/mirror";
    }

    @Override
    public int run(List<String> arguments, OperationOutput output) throws Exception {
        Optional<Flags> flags = Flags.parse(arguments);
        if (flags.isEmpty()) {
            output.line("Usage: " + usage());
            return WRONG_USAGE;
        }
        return cache.fill(distribution.resolve(flags.get().candidates()), flags.get().books(), flags.get().parallel(), output::line);
    }

    record Flags(String candidates, Optional<Integer> books, int parallel) {

        static Optional<Flags> parse(List<String> arguments) {
            if (arguments.size() % 2 != 0) {
                return Optional.empty();
            }
            Flags flags = new Flags(DEFAULT_CANDIDATES, Optional.of(DEFAULT_BOOKS), DEFAULT_PARALLEL);
            for (int index = 0; index < arguments.size(); index += 2) {
                Optional<Flags> next = flags.with(arguments.get(index), arguments.get(index + 1));
                if (next.isEmpty()) {
                    return Optional.empty();
                }
                flags = next.get();
            }
            return Optional.of(flags);
        }

        private Optional<Flags> with(String flag, String value) {
            boolean count = value.matches("[1-9][0-9]{0,5}");
            return switch (flag) {
                case "--candidates" -> Optional.of(new Flags(value, books, parallel));
                case "--books" -> value.equals(ALL) ? Optional.of(new Flags(candidates, Optional.empty(), parallel))
                        : count ? Optional.of(new Flags(candidates, Optional.of(Integer.parseInt(value)), parallel)) : Optional.empty();
                case "--parallel" -> count ? Optional.of(new Flags(candidates, books, Integer.parseInt(value))) : Optional.empty();
                default -> Optional.empty();
            };
        }
    }
}
