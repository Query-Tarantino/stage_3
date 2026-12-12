package org.ulpgc.tarantino.devops.monitor.adapters.operations;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.deployment.commands.Enrollment;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.monitor.commands.CollectLogs;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/** {@code monitor.collect <run dir> [<trial>]}, which replaces {@code cluster/collect.sh} (SPEC §9, §14.8). */
public final class CollectOperation implements Operation {

    public static final OperationName NAME = OperationName.parse("monitor.collect");
    private static final int WRONG_USAGE = 2;

    private final Enrollment enrollment;
    private final CollectLogs collect;
    private final Path root;

    public CollectOperation(Enrollment enrollment, CollectLogs collect, Path root) {
        this.enrollment = enrollment;
        this.collect = collect;
        this.root = root;
    }

    @Override
    public OperationName name() {
        return NAME;
    }

    @Override
    public String usage() {
        return NAME + " <run dir> [<trial>]";
    }

    @Override
    public int run(List<String> arguments, OperationOutput output) throws InterruptedException {
        Optional<Path> runDirectory = arguments.isEmpty() || arguments.size() > 2 ? Optional.empty()
                : Optional.of(root.resolve(arguments.getFirst())).filter(Files::isDirectory);
        if (runDirectory.isEmpty()) {
            output.line("Usage: " + usage() + ": copies the logs of every process of every node into the run");
            return WRONG_USAGE;
        }
        Group group = enrollment.refresh().orElseThrow(() -> new IllegalStateException("This computer has no group"));
        return collect.collect(group, runDirectory.get(), arguments.stream().skip(1).findFirst(), output);
    }
}
