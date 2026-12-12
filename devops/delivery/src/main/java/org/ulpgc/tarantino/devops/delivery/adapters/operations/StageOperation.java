package org.ulpgc.tarantino.devops.delivery.adapters.operations;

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

/** {@code delivery.stage <directory> <version>}: create the jpackage input from this source checkout. */
public final class StageOperation implements Operation {

    public static final OperationName NAME = OperationName.parse("delivery.stage");
    private static final String VERSION = "3\\.[0-9]{1,9}\\.0";

    private final Distribution distribution;
    private final Supplier<Optional<Path>> desktopJar;
    private final Clock clock;

    public StageOperation(Distribution distribution, Supplier<Optional<Path>> desktopJar, Clock clock) {
        this.distribution = distribution;
        this.desktopJar = desktopJar;
        this.clock = clock;
    }

    @Override public OperationName name() { return NAME; }
    @Override public String usage() { return NAME + " <directory> <3.<n>.0>"; }

    @Override
    public int run(List<String> arguments, OperationOutput output) throws Exception {
        if (arguments.size() != 2 || !arguments.getLast().matches(VERSION)) {
            output.line("Usage: " + usage());
            return 2;
        }
        Path destination = distribution.root().resolve(arguments.getFirst()).toAbsolutePath().normalize();
        if (distribution.manifest().isPresent()) {
            output.line("A package is staged from a source checkout, not from another package");
            return 1;
        }
        Optional<Path> jar = desktopJar.get();
        if (jar.isEmpty()) {
            output.line("Run it from the desktop jar: this JVM did not start from one");
            return 1;
        }
        if (Files.exists(destination)) {
            output.line(destination + " already exists");
            return 1;
        }
        var manifest = new StageDistribution(distribution.root())
                .stage(jar.get(), destination, arguments.getLast(), distribution.commit(), clock.instant());
        output.line("Staged " + manifest.version() + " at " + manifest.commit() + " in " + destination
                + ": " + manifest.files().size() + " files");
        return 0;
    }
}
