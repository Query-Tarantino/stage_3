package org.ulpgc.tarantino.devops.integrationtest.model.comparison;

import java.util.List;

/**
 * An experiment of block {@code comparison} (SPEC §9): its hypotheses, stated before measuring, and the trials of one
 * repetition, which every repetition runs in that order.
 */
public record ComparisonExperiment(String name, List<String> hypotheses, List<Trial> perRepetition) {

    public ComparisonExperiment {
        hypotheses = List.copyOf(hypotheses);
        perRepetition = List.copyOf(perRepetition);
    }

    public List<Trial> trials(List<Integer> repetitions) {
        return repetitions.stream().flatMap(repetition -> perRepetition.stream().map(trial -> trial.inRepetition(repetition))).toList();
    }

    public boolean searches() {
        return perRepetition.stream().anyMatch(Trial::searches);
    }
}
