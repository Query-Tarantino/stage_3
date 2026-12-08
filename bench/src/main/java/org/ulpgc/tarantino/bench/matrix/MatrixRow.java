package org.ulpgc.tarantino.bench.matrix;

import java.util.Optional;
import java.util.stream.Stream;

/**
 * One row of {@code matrix.csv} (SPEC §13.4): a worker and a task, its round and assignment, how many operations it
 * performed, and the first one as evidence, with its instant, log file and line. A row without operations is an empty
 * cell, and the run fails.
 */
record MatrixRow(String node, String workerId, MatrixTask task, Integer round, Integer assignment, long count, Optional<LogLine> evidence) {

    static final String HEADER = "node,worker_id,task,round,assignment,count,evidence_id,evidence_at,evidence_file,evidence_line";

    private static final String SEPARATOR = ",";
    private static final String NONE = "";

    static MatrixRow empty(String node, String workerId, MatrixTask task) {
        return new MatrixRow(node, workerId, task, null, null, 0, Optional.empty());
    }

    boolean isEmpty() {
        return count == 0;
    }

    String csv() {
        return String.join(SEPARATOR, Stream.of(node, workerId, task.value(), text(round), text(assignment), String.valueOf(count),
                evidence.map(task::evidenceId).orElse(NONE), evidence.map(line -> line.at().toString()).orElse(NONE),
                evidence.map(LogLine::file).orElse(NONE), evidence.map(line -> String.valueOf(line.lineNumber())).orElse(NONE)).toList());
    }

    private static String text(Integer value) {
        return value == null ? NONE : String.valueOf(value);
    }
}
