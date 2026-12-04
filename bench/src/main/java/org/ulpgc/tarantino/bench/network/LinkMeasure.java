package org.ulpgc.tarantino.bench.network;

import java.util.Locale;

/** What one ordered pair of computers measured, in the units of {@code network.csv} (SPEC §9). */
public record LinkMeasure(double rttP50Micros, double rttP99Micros, double throughputMibPerSecond) {

    /** {@code rtt_p50_us,rtt_p99_us,throughput_mib_s}, as {@code network-client} prints it and {@code network.csv} keeps it. */
    public String csvValues() {
        return String.format(Locale.ROOT, "%.1f,%.1f,%.2f", rttP50Micros, rttP99Micros, throughputMibPerSecond);
    }
}
