package org.ulpgc.tarantino.devops.delivery;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;

import java.nio.file.Path;
import java.util.List;

/** {@code delivery.manifest}: writes distribution.json for a completed app image. */
public final class ManifestOperation implements Operation {

    public static final OperationName NAME = OperationName.parse("delivery.manifest");

    @Override public OperationName name() { return NAME; }
    @Override public String usage() { return NAME + " <package-root> <version> <40-character commit>"; }

    @Override
    public int run(List<String> arguments, OperationOutput output) {
        if (arguments.size() != 3) {
            output.line("Usage: " + usage());
            return 2;
        }
        try {
            output.line("Wrote " + DistributionManifestWriter.write(Path.of(arguments.get(0)), arguments.get(1), arguments.get(2)));
            return 0;
        } catch (Exception failure) {
            output.line(failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage());
            return 1;
        }
    }
}
