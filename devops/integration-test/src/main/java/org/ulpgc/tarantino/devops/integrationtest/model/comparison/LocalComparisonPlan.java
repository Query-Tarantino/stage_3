package org.ulpgc.tarantino.devops.integrationtest.model.comparison;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * The trials of {@code local-comparison} (SPEC §9): both designs with one to four worker processes on one computer, the
 * designs and process counts of {@code TARANTINO_DESIGNS} and {@code TARANTINO_LOCAL_PROCESSES}, interleaved by repetition.
 */
public record LocalComparisonPlan(BlockSettings settings, List<String> designs, List<Integer> processes) {

    public static final String NAME = "local-comparison";
    public static final List<String> HYPOTHESES = List.of(
            "Single host: every process of the stack, the load generator included, shares this computer's CPUs, memory and disk; P<n> is n worker processes on it, so every scaling is of processes, never of machines",
            "Local H1: P1 local indexes 10 to 30 books/s and P1 grid at least twice that, because grid's postings go to the worker's own member and MongoDB only gets the batch document",
            "Local H2: from P1 to P4, local indexing grows by x1.2 to 1.8 and grid by x1.3 to 2.0: the extra processes share the same cores and the same MongoDB",
            "Local H3: at P1 grid and local answer with the same search p95 within 20 %; from P2 on grid's p95 is higher, by its term tasks to other members, which here cross loopback instead of the network",
            "Local H4: process_memory of each worker stays flat in local, the whole index in every instance, and falls in grid with each process added, the index split among the members");

    private static final String DESIGNS = "TARANTINO_DESIGNS";
    private static final String PROCESSES = "TARANTINO_LOCAL_PROCESSES";
    private static final List<String> KNOWN_DESIGNS = List.of("local", "grid");
    private static final List<String> KNOWN_PROCESSES = List.of("1", "2", "3", "4");
    private static final String SPACES = "\\s+";

    /** One trial: its name, its design and its worker processes. */
    public record LocalTrial(String name, String design, int processes) {
    }

    public static LocalComparisonPlan of(Map<String, String> environment, BlockSettings settings) {
        List<String> designs = listed(environment.getOrDefault(DESIGNS, String.join(" ", KNOWN_DESIGNS)), KNOWN_DESIGNS, DESIGNS);
        List<Integer> processes = listed(environment.getOrDefault(PROCESSES, String.join(" ", KNOWN_PROCESSES)), KNOWN_PROCESSES, PROCESSES)
                .stream().map(Integer::valueOf).toList();
        return new LocalComparisonPlan(settings, designs, processes);
    }

    public List<LocalTrial> trials(int repetition) {
        return processes.stream().flatMap(count -> designs.stream()
                .map(design -> new LocalTrial("design-" + design + "-config-P" + count + "-rep-" + repetition, design, count))).toList();
    }

    /** What {@code --dry-run} prints. */
    public List<String> describe(long corpusBooks) {
        Stream<String> corpus = Stream.of("Corpus: the " + corpusBooks + " books of benchmarks/mirror; search phases of "
                + String.join(" ", settings.clients().stream().map(String::valueOf).toList()) + " clients through the gateway of the stack");
        Stream<String> trials = settings.repetitions().stream().flatMap(repetition -> trials(repetition).stream())
                .map(trial -> "Trial " + trial.name() + ": design " + trial.design() + " with " + trial.processes() + " worker processes on this computer");
        return Stream.of(HYPOTHESES.stream(), corpus, trials).flatMap(lines -> lines).toList();
    }

    private static List<String> listed(String value, List<String> known, String variable) {
        List<String> chosen = Arrays.stream(value.strip().split(SPACES)).toList();
        if (!known.containsAll(chosen)) {
            throw new IllegalArgumentException(variable + " takes only " + String.join(" ", known) + ", not " + value);
        }
        return chosen;
    }
}
