package org.ulpgc.tarantino.bench.manifest;

import java.util.Map;

/**
 * One trial of a run with trials (SPEC §9): its name and how each service ran once its stack was up, on the
 * development stack in {@code services} and on the lab in {@code nodes}, the processes of each node by its name.
 */
public record Trial(String name, Map<String, ServiceConfiguration> services, Map<String, Map<String, ServiceConfiguration>> nodes) {
}
