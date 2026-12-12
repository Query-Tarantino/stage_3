package org.ulpgc.tarantino.devops.deployment.ports;

import org.ulpgc.tarantino.devops.deployment.model.deploy.DockerMode;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Docker on this computer, running {@code cluster/compose.node.yml} with this node's {@code node.env} (SPEC §2.4 and §14.4). */
public interface NodeEngine {

    DockerMode mode();

    /** Writes {@code TARANTINO_HOME/node.env} with these variables and the paths this computer adds to them. */
    void environment(Map<String, String> variables);

    boolean hasEnvironment();

    /** The images the services of {@code node.env}'s profiles run. */
    List<String> images(Consumer<String> lines);

    boolean present(String image);

    int pull(String image, Consumer<String> lines);

    /** {@code docker compose} with this node's files and {@code node.env}, and these arguments; its exit code. */
    int compose(List<String> arguments, Consumer<String> lines);
}
