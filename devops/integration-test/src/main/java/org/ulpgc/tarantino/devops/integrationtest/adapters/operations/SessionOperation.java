package org.ulpgc.tarantino.devops.integrationtest.adapters.operations;

import org.ulpgc.tarantino.devops.core.model.OperationName;
import org.ulpgc.tarantino.devops.core.ports.Operation;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.commands.LabSessions;

import java.util.List;

/**
 * {@code integration-test.session-start} and {@code integration-test.session-end <name> <email>}, which replace
 * {@code cluster/session.sh start} and {@code end} (SPEC §2.4, §14.8).
 */
public final class SessionOperation implements Operation {

    public static final String START = "integration-test.session-start";
    public static final String END = "integration-test.session-end";
    private static final int WRONG_USAGE = 2;

    private final LabSessions sessions;
    private final boolean start;

    private SessionOperation(LabSessions sessions, boolean start) {
        this.sessions = sessions;
        this.start = start;
    }

    public static List<Operation> both(LabSessions sessions) {
        return List.of(new SessionOperation(sessions, true), new SessionOperation(sessions, false));
    }

    @Override
    public OperationName name() {
        return OperationName.parse(start ? START : END);
    }

    @Override
    public String usage() {
        return start ? START + ": checks the group's nodes, writes the inventory and measures the network as the session's first run"
                : END + " <name> <email>: tears the group down, archives the runs and commits them on runs/<session_id> with that name and email";
    }

    @Override
    public boolean changesDeployment() {
        return true;
    }

    @Override
    public int run(List<String> arguments, OperationOutput output) throws InterruptedException {
        if (start ? !arguments.isEmpty() : arguments.size() != 2) {
            output.line("Usage: " + usage());
            return WRONG_USAGE;
        }
        if (start) {
            return sessions.start(List.of(START), output);
        }
        return sessions.end(arguments.getFirst(), arguments.getLast(), output);
    }
}
