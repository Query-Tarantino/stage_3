package org.ulpgc.tarantino.bench.comparison;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * One design and one configuration of block {@code comparison}: {@code configuration} is the configuration of the trial,
 * as {@code W4}, followed by any other factor of its {@code summary.csv} row, as {@code W4,clients=32} or
 * {@code W4,backups=0}, the other factors in alphabetical order so that their order in a row cannot split a cell. A
 * {@code design-comparison} row must name both its design and its configuration; a variant runs
 * at {@code W4}, and its design is the one its experiment fixes or the one its row names.
 */
record Cell(Experiment experiment, String design, String configuration) {

    static final String DESIGN = "design";
    static final String CONFIG = "config";
    static final String FACTOR_SEPARATOR = ",";
    static final String ASSIGNMENT = "=";

    /** The cell of a {@code summary.csv} configuration such as {@code design=local,config=W2,clients=32}. */
    static Cell of(Experiment experiment, String summaryConfiguration) {
        Map<String, String> factors = factors(summaryConfiguration);
        String design = experiment.design().orElseGet(() -> required(factors, DESIGN, summaryConfiguration));
        String configuration = experiment.isVariant()
                ? factors.getOrDefault(CONFIG, Experiment.BASE_CONFIGURATION)
                : required(factors, CONFIG, summaryConfiguration);
        factors.remove(DESIGN);
        factors.remove(CONFIG);
        return new Cell(experiment, design, label(configuration, factors));
    }

    /**
     * The cell of a trial named by its parts, for the values a tool derives from a trial rather than from a summary
     * row.
     */
    static Cell of(Experiment experiment, String design, String configuration, Map<String, String> others) {
        return new Cell(experiment, design, label(configuration, others));
    }

    /** The {@code design-comparison} cell a variant is compared with: the same design and its configuration without the variant's factor. */
    Cell base() {
        Map<String, String> factors = factors(otherFactors());
        experiment.variantFactor().ifPresent(factors::remove);
        return new Cell(Experiment.DESIGN_COMPARISON, design, label(Experiment.BASE_CONFIGURATION, factors));
    }

    /** The same design and other factors at another configuration, as {@code W1} for the scaling. */
    Cell at(String otherConfiguration) {
        return new Cell(experiment, design, label(otherConfiguration, factors(otherFactors())));
    }

    /** The configuration alone, {@code W2P4} of {@code W2P4,clients=32}. */
    String configurationName() {
        int separator = configuration.indexOf(FACTOR_SEPARATOR);
        return separator < 0 ? configuration : configuration.substring(0, separator);
    }

    /** The other factors, {@code clients=32} of {@code W2P4,clients=32}, empty without them. */
    String otherFactors() {
        int separator = configuration.indexOf(FACTOR_SEPARATOR);
        return separator < 0 ? "" : configuration.substring(separator + 1);
    }

    private static Map<String, String> factors(String configuration) {
        Map<String, String> factors = new LinkedHashMap<>();
        for (String factor : configuration.split(FACTOR_SEPARATOR)) {
            String[] pair = factor.split(ASSIGNMENT, 2);
            if (pair.length == 2) {
                factors.put(pair[0].strip(), pair[1].strip());
            }
        }
        return factors;
    }

    private static String required(Map<String, String> factors, String factor, String configuration) {
        String value = factors.get(factor);
        if (value == null) {
            throw new IllegalArgumentException("No " + factor + " in the summary configuration " + configuration);
        }
        return value;
    }

    private static String label(String configuration, Map<String, String> others) {
        if (others.isEmpty()) {
            return configuration;
        }
        return configuration + FACTOR_SEPARATOR + others.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(factor -> factor.getKey() + ASSIGNMENT + factor.getValue())
                .collect(Collectors.joining(FACTOR_SEPARATOR));
    }
}
