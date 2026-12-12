package org.ulpgc.tarantino.bench.comparison;

import java.util.List;

/**
 * One repetition's value of one metric in one cell, and the raw values behind it when the metric has them, for the
 * pooled percentiles of {@code comparison.csv} (SPEC §9). A {@code summary.csv} row brings only its value.
 */
record Measurement(Cell cell, String metric, String unit, double value, List<Double> pooled) {

    Measurement {
        pooled = List.copyOf(pooled);
    }

    static Measurement ofValue(Cell cell, String metric, String unit, double value) {
        return new Measurement(cell, metric, unit, value, List.of());
    }
}
