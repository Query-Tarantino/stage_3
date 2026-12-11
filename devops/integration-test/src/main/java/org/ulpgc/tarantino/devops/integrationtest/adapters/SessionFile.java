package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.ulpgc.tarantino.devops.core.adapters.EnvFiles;
import org.ulpgc.tarantino.devops.integrationtest.ports.LabSession;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/** {@code TARANTINO_HOME/session.env}, which {@code deployment.session-start} writes, as {@code session.sh start} wrote its own. */
public final class SessionFile implements LabSession {

    public static final String FILE = "session.env";
    private static final String LAB_NETWORK_RUN_ID = "LAB_NETWORK_RUN_ID";

    private final Path file;

    public SessionFile(Path home) {
        this.file = home.resolve(FILE);
    }

    @Override
    public Optional<String> labNetworkRunId() {
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        return Optional.ofNullable(EnvFiles.read(file).get(LAB_NETWORK_RUN_ID)).filter(runId -> !runId.isBlank());
    }
}
