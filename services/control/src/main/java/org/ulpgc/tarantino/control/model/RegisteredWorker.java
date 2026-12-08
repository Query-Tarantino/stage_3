package org.ulpgc.tarantino.control.model;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * A worker as {@code GET /control/workers} lists it (SPEC §6.5): its document in {@code workers} (SPEC §4.3) and whether
 * it is alive by the server's clock. {@code threads} are the thread counts “Register a worker” wrote, which §9's manifest
 * records for each worker.
 */
public record RegisteredWorker(String workerId, String node, String host, int port, Map<String, Integer> threads, boolean alive, List<String> rolesAssigned,
                               List<String> rolesActive, int assignment, Instant startedAt, Instant heartbeatAt) {
}
