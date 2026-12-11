package org.ulpgc.tarantino.devops.delivery.adapters.operations;

import org.ulpgc.tarantino.common.distribution.DistributionManifest;
import org.ulpgc.tarantino.devops.core.adapters.Distribution;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.delivery.commands.StageDistribution;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * {@code delivery.stage <directory> <version>}: the input of {@code jpackage} for this clone's commit, which
 * {@code .github/workflows/desktop.yml} packs (SPEC §14.1). Only from a clone, and only from the desktop jar.
 */
public final class StageOperation implements Operation {

    public static final OperationName NAME = OperationName.parse("delivery.stage");
    private static final String VERSION = "3\\.[0-9]{1,9}\\.0";
    private static final int WRONG_USAGE = 2;

    private final Distribution distribution;
    private final Supplier<Optional<Path>> desktopJar;
    private final Clock clock;

    public StageOperation(Distribution distribution, Supplier<Optional<Path>> desktopJar, Clock clock) {
        this.distribution = distribution;
        this.desktopJar = desktopJar;
        this.clock = clock;
    }

    @Override
    public OperationName name() {
        return NAME;
    }

    @Override
    public String usage() {
        return NAME + " <directory> <3.<n>.0>: the jar, cluster/, workload/ and distribution.json that jpackage packs";
    }

    @Override
    public int run(List<String> arguments, OperationOutput output) throws Exception {
        if (arguments.size() != 2 || !arguments.getLast().matches(VERSION)) {
            output.line("Usage: " + usage());
            return WRONG_USAGE;
        }
        Path directory = distribution.root().resolve(arguments.getFirst());
        Optional<String> refusal = refusal(directory);
        if (refusal.isPresent()) {
            output.line(refusal.get());
            return 1;
        }
        DistributionManifest staged = new StageDistribution(distribution.root())
                .stage(desktopJar.get().orElseThrow(), directory, arguments.getLast(), distribution.commit(), clock.instant());
        output.line("Staged " + staged.version() + " at " + staged.commit() + " in " + directory + ": " + staged.files().size() + " files");
        return 0;
    }

    private Optional<String> refusal(Path directory) throws Exception {
        if (distribution.manifest().isPresent()) {
            return Optional.of("A package is staged from a clone, not from another package");
        }
        if (desktopJar.get().isEmpty()) {
            return Optional.of("Run it from the desktop jar: this JVM did not start from one");
        }
        if (Files.exists(directory)) {
            return Optional.of(directory + " already exists");
        }
        return Optional.empty();
    }
}
