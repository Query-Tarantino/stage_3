package org.ulpgc.tarantino.bench.manifest;

import org.ulpgc.tarantino.bench.run.EnvFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

/**
 * The session a lab run belongs to (SPEC §2.4 and §9): its {@code session_id} and the {@code run_id} of its
 * {@code lab-network} run, from {@code ~/tarantino/session.env}, and its {@code cluster/inventory.env}; and what was
 * deployed when the run started, from the {@code cluster/deployment.env} that {@code deploy.sh} writes next to the
 * inventory and {@code teardown.sh} deletes: the design, the configuration and the variant variables it passed on, or
 * {@code null} with nothing deployed.
 */
public record LabSession(String sessionId, String labNetworkRunId, Map<String, String> inventory, Map<String, String> deployment) {

    static final String SESSION_ID = "SESSION_ID";
    static final String LAB_NETWORK_RUN_ID = "LAB_NETWORK_RUN_ID";
    static final String DEPLOYMENT_FILE = "deployment.env";

    public static LabSession read(Path sessionEnv, Path inventory) {
        Map<String, String> session = EnvFile.read(sessionEnv);
        return new LabSession(required(session, SESSION_ID, sessionEnv), required(session, LAB_NETWORK_RUN_ID, sessionEnv),
                EnvFile.read(inventory), deployment(inventory.resolveSibling(DEPLOYMENT_FILE)));
    }

    private static Map<String, String> deployment(Path file) {
        return Files.exists(file) ? EnvFile.read(file) : null;
    }

    private static String required(Map<String, String> variables, String name, Path file) {
        return Optional.ofNullable(variables.get(name))
                .filter(value -> !value.isBlank())
                .orElseThrow(() -> new IllegalStateException(file + " has no " + name + ": start the session with session.sh"));
    }
}
