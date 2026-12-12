package org.ulpgc.tarantino.devops.integrationtest.ports;

import java.nio.file.Path;
import java.util.Optional;
import java.util.function.Consumer;

/** The runs of a session as it ends (SPEC §2.4, §9): archived for the team's Drive, and on their branch {@code runs/<session_id>}. */
public interface SessionRuns {

    /** {@code runs-<session_id>.zip} with all of {@code benchmarks/runs}, as the operator archived it before {@code session.sh end}. */
    Path archive(String sessionId);

    /** From a clone, the branch with them on top of its commit, pushed when git can; empty from a package, which has no git. */
    Optional<String> branch(String sessionId, String name, String email, Consumer<String> lines);
}
