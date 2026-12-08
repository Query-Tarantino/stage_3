package org.ulpgc.tarantino.bench.record;

import org.ulpgc.tarantino.bench.containers.HostStats;

import java.time.Instant;
import java.util.Locale;

/**
 * One row of a node's {@code host.csv} (SPEC §9): the columns of {@link HostStats}, the CPU of the whole node in percent
 * of one core and its memory in use, then the bytes received and sent so far on its {@code TARANTINO_INTERFACE_<node>}.
 */
record NodeHostSample(Instant at, double cpuPercent, long memoryUsedBytes, long receivedBytes, long sentBytes) {

    static final String CSV_HEADER = HostStats.CSV_HEADER + ",received_bytes,sent_bytes";

    String csvRow() {
        return String.format(Locale.ROOT, "%s,%d,%d", new HostStats(at, cpuPercent, memoryUsedBytes).csvRow(), receivedBytes, sentBytes);
    }
}
