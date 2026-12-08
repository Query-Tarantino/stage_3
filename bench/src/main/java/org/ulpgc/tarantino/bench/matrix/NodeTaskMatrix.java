package org.ulpgc.tarantino.bench.matrix;

import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * The node-by-task matrix of {@code role-rotation} (SPEC §13.4) from the lines of the run. Each round gives every
 * worker one assignment and three of them a role, so rounds 0 to 3 are the last four assignments with which any role
 * reached {@code ACTIVE}; a worker performs a task from the instant its role reaches {@code ACTIVE} in its round until
 * that role starts {@code STOPPING}.
 */
final class NodeTaskMatrix {

    static final int ROUNDS = 4;

    private static final String ACTIVE = "ACTIVE";
    private static final String STOPPING = "STOPPING";
    private static final String WORKER = "worker";
    private static final String NODE = "node";
    private static final String NAME = "name";
    private static final String TO = "to";
    private static final String ASSIGNMENT = "assignment";

    private final List<LogLine> lines;

    NodeTaskMatrix(List<LogLine> lines) {
        this.lines = lines;
    }

    List<MatrixRow> rows() {
        List<Integer> rounds = rounds();
        return workers().entrySet().stream()
                .flatMap(worker -> Arrays.stream(MatrixTask.values()).map(task -> row(worker.getKey(), worker.getValue(), task, rounds)))
                .toList();
    }

    private Map<String, String> workers() {
        return lines.stream()
                .filter(line -> line.kind().equals(LogLine.ROLE))
                .collect(Collectors.toMap(line -> line.field(WORKER), line -> line.field(NODE), (first, second) -> first,
                        TreeMap::new));
    }

    private MatrixRow row(String workerId, String node, MatrixTask task, List<Integer> rounds) {
        Optional<LogLine> active = roleLines(workerId)
                .filter(line -> line.field(NAME).equals(task.role()) && line.field(TO).equals(ACTIVE))
                .filter(line -> rounds.contains(assignment(line)))
                .reduce((first, last) -> last);
        if (active.isEmpty()) {
            return MatrixRow.empty(node, workerId, task);
        }
        Instant from = active.get().at();
        Instant until = stoppedAt(workerId, task, from);
        List<LogLine> work = lines.stream()
                .filter(line -> line.field(WORKER).equals(workerId) && task.proves(line))
                .filter(line -> !line.at().isBefore(from) && line.at().isBefore(until))
                .sorted(Comparator.comparing(LogLine::at))
                .toList();
        long count = work.stream().map(task::evidenceId).distinct().count();
        int assignment = assignment(active.get());
        return new MatrixRow(node, workerId, task, rounds.indexOf(assignment), assignment, count, work.stream().findFirst());
    }

    private List<Integer> rounds() {
        List<Integer> assignments = lines.stream()
                .filter(line -> line.kind().equals(LogLine.ROLE) && line.field(TO).equals(ACTIVE))
                .map(NodeTaskMatrix::assignment)
                .distinct()
                .sorted()
                .toList();
        return IntStream.range(Math.max(0, assignments.size() - ROUNDS), assignments.size()).mapToObj(assignments::get).toList();
    }

    private Instant stoppedAt(String workerId, MatrixTask task, Instant from) {
        return roleLines(workerId)
                .filter(line -> line.field(NAME).equals(task.role()) && line.field(TO).equals(STOPPING) && line.at().isAfter(from))
                .map(LogLine::at)
                .min(Comparator.naturalOrder())
                .orElse(Instant.MAX);
    }

    private Stream<LogLine> roleLines(String workerId) {
        return lines.stream().filter(line -> line.kind().equals(LogLine.ROLE) && line.field(WORKER).equals(workerId));
    }

    private static int assignment(LogLine line) {
        return Integer.parseInt(line.field(ASSIGNMENT));
    }
}
