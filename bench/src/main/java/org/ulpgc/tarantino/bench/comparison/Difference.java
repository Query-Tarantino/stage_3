package org.ulpgc.tarantino.bench.comparison;

import org.apache.commons.math3.distribution.TDistribution;

import java.util.List;
import java.util.Optional;

/**
 * The difference of two means over repetitions, {@code second - first}, with the half-width of its 95 % CI by Welch's
 * t with the Welch–Satterthwaite degrees of freedom. It differs only when the CI is known and smaller than the
 * difference; otherwise it is inconclusive (SPEC §9 and PDF §4.3).
 */
record Difference(double firstMean, double secondMean, Optional<Double> ci95) {

    static final String DIFFER = "yes";
    static final String INCONCLUSIVE = "inconclusive";

    private static final double UPPER_TAIL = 0.975;
    private static final int MINIMUM_REPETITIONS = 2;

    static Difference of(List<Double> first, List<Double> second) {
        return new Difference(mean(first), mean(second), halfWidth(first, second));
    }

    double difference() {
        return secondMean - firstMean;
    }

    String verdict() {
        return ci95.filter(halfWidth -> Math.abs(difference()) > halfWidth).isPresent() ? DIFFER : INCONCLUSIVE;
    }

    private static Optional<Double> halfWidth(List<Double> first, List<Double> second) {
        if (first.size() < MINIMUM_REPETITIONS || second.size() < MINIMUM_REPETITIONS) {
            return Optional.empty();
        }
        double firstShare = variance(first) / first.size();
        double secondShare = variance(second) / second.size();
        double standardError = Math.sqrt(firstShare + secondShare);
        if (standardError == 0) {
            return Optional.of(0.0);
        }
        double degreesOfFreedom = Math.pow(firstShare + secondShare, 2)
                / (Math.pow(firstShare, 2) / (first.size() - 1) + Math.pow(secondShare, 2) / (second.size() - 1));
        return Optional.of(new TDistribution(degreesOfFreedom).inverseCumulativeProbability(UPPER_TAIL) * standardError);
    }

    private static double mean(List<Double> values) {
        return values.stream().mapToDouble(Double::doubleValue).average().orElse(Double.NaN);
    }

    private static double variance(List<Double> values) {
        double mean = mean(values);
        return values.stream().mapToDouble(value -> (value - mean) * (value - mean)).sum() / (values.size() - 1);
    }
}
