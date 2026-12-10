package org.ulpgc.tarantino.frontend.adapters.cli;

import org.ulpgc.tarantino.devops.core.commands.OperationCatalog;
import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;

import java.io.PrintStream;
import java.util.List;
import java.util.Optional;

/** {@code query-tarantino <area> <operation> <argument>…}: one operation, in the foreground, with its exit code (SPEC §14.2). */
public final class CommandLine {

    public static final int WRONG_USAGE = 2;
    private static final int NAME_PARTS = 2;

    private final OperationCatalog catalog;
    private final PrintStream out;

    public CommandLine(OperationCatalog catalog, PrintStream out) {
        this.catalog = catalog;
        this.out = out;
    }

    public int run(List<String> arguments) throws Exception {
        Optional<Operation> operation = arguments.size() < NAME_PARTS ? Optional.empty() : find(arguments.get(0), arguments.get(1));
        if (operation.isEmpty()) {
            out.println("Usage: query-tarantino <area> <operation> <argument>...");
            catalog.all().forEach(known -> out.println("  " + known.usage()));
            return WRONG_USAGE;
        }
        return operation.get().run(arguments.subList(NAME_PARTS, arguments.size()), new OperationOutput() {
            @Override
            public void line(String text) {
                out.println(text);
            }

            @Override
            public void run(String runId) {
                out.println("Run " + runId);
            }
        });
    }

    private Optional<Operation> find(String area, String operation) {
        try {
            return catalog.find(new OperationName(area, operation));
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }
}
