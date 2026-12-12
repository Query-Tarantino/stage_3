package org.ulpgc.tarantino.devops.integrationtest.model.comparison;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

/**
 * What every experiment of block {@code comparison} reads from its environment (SPEC §4.7): the repetitions it runs, the
 * clients of each search phase and the longest wait for a phase, with the defaults of {@code comparison-block.sh}.
 */
public record BlockSettings(List<Integer> repetitions, List<Integer> clients, String phaseTimeoutSeconds) {

    private static final String REPETITIONS = "TARANTINO_REPETITIONS";
    private static final String CLIENTS = "TARANTINO_CLIENTS_LIST";
    private static final String PHASE_TIMEOUT = "TARANTINO_PHASE_TIMEOUT_SECONDS";
    private static final String DEFAULT_REPETITIONS = "3";
    private static final String DEFAULT_CLIENTS = "8 32";
    private static final String DEFAULT_PHASE_TIMEOUT = "1800";
    private static final String POSITIVE = "[1-9][0-9]*";
    private static final String SPACES = "\\s+";

    public BlockSettings {
        repetitions = List.copyOf(repetitions);
        clients = List.copyOf(clients);
    }

    /** Every repetition, or only the one {@code --repetition} names, which must be one of them. */
    public static BlockSettings of(Map<String, String> environment, Optional<String> onlyRepetition) {
        String count = environment.getOrDefault(REPETITIONS, DEFAULT_REPETITIONS);
        if (!count.matches(POSITIVE)) {
            throw new IllegalArgumentException(REPETITIONS + " must be a positive integer, not " + count);
        }
        List<Integer> every = IntStream.rangeClosed(1, Integer.parseInt(count)).boxed().toList();
        List<Integer> chosen = onlyRepetition.map(only -> List.of(repetition(only, every))).orElse(every);
        List<Integer> clients = Arrays.stream(environment.getOrDefault(CLIENTS, DEFAULT_CLIENTS).strip().split(SPACES)).map(Integer::valueOf).toList();
        return new BlockSettings(chosen, clients, environment.getOrDefault(PHASE_TIMEOUT, DEFAULT_PHASE_TIMEOUT));
    }

    private static int repetition(String only, List<Integer> every) {
        if (!only.matches(POSITIVE) || !every.contains(Integer.parseInt(only))) {
            throw new IllegalArgumentException("--repetition is one of 1 to " + every.size() + ", not " + only);
        }
        return Integer.parseInt(only);
    }
}
