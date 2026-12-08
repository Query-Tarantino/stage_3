package org.ulpgc.tarantino.bench.manifest;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;

/** What the lab manifest asks the running cluster (SPEC §6.5 and §6.8). */
public interface ClusterApi {

    /** Every worker of {@code GET /control/workers}, as it answers them. */
    List<JsonNode> workers();

    /** The clock of the process at {@code host:port}, from its {@code GET /internal/time}. */
    Instant now(String host, int port);
}
