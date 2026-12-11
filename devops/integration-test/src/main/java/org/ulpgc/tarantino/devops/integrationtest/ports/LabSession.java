package org.ulpgc.tarantino.devops.integrationtest.ports;

import java.util.Optional;

/** The session this operator machine started (SPEC §2.4): its {@code lab-network} run, whose id ends with its commit. */
public interface LabSession {

    Optional<String> labNetworkRunId();
}
