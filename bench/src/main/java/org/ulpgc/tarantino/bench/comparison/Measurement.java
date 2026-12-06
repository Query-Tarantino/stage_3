package org.ulpgc.tarantino.bench.comparison;

/** One repetition's value of one metric in one cell: a {@code summary.csv} row of a run that holds one repetition. */
record Measurement(Cell cell, String metric, String unit, double value) {
}
