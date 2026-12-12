package org.ulpgc.tarantino.bench.network;

import java.util.Locale;

/** What one ordered pair of computers measured, in the units of {@code network.csv} (SPEC §9). */
public record LinkMeasure(double rttP50Micros, double rttP99Micros, double throughputMibPerSecond) {

    private static final String SEPARATOR = ",";
    private static final int COLUMNS = 3;

    /** The line {@code network-client} printed. */
    public static LinkMeasure parse(String csvValues) {
        String[] values = csvValues.strip().split(SEPARATOR);
        if (values.length != COLUMNS) {
            throw new IllegalArgumentException("Not a link measure: " + csvValues);
        }
        return new LinkMeasure(Double.parseDouble(values[0]), Double.parseDouble(values[1]), Double.parseDouble(values[2]));
    }

    /** {@code rtt_p50_us,rtt_p99_us,throughput_mib_s}, as {@code network-client} prints it and {@code network.csv} keeps it. */
    public String csvValues() {
        return String.format(Locale.ROOT, "%.1f,%.1f,%.2f", rttP50Micros, rttP99Micros, throughputMibPerSecond);
    }
}
