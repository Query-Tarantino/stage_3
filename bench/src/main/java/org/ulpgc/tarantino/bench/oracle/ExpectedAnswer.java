package org.ulpgc.tarantino.bench.oracle;

import java.util.List;

/** The expected answer to one query (SPEC §9): its {@code total} and its {@code book_id}s in order. */
public record ExpectedAnswer(String query, int total, List<Integer> bookIds) {
}
