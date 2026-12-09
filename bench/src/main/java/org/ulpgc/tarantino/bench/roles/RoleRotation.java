package org.ulpgc.tarantino.bench.roles;

import java.util.List;

/**
 * The rounds of {@code role-rotation} (SPEC §13.4): in round {@code r} the worker of {@code n<i>} gets the entry at
 * position {@code (i − 1 + r) mod 4} of {@code crawler}, {@code indexer}, {@code query} and an empty list, then the
 * round ingests the books at positions {@code 100r + 1} to {@code 100r + 100} of tranche 1 and sends 100 searches.
 */
final class RoleRotation {

    static final List<List<String>> ASSIGNMENTS = List.of(List.of("crawler"), List.of("indexer"), List.of("query"), List.of());
    static final int ROUNDS = ASSIGNMENTS.size();
    static final int BOOKS_PER_ROUND = 100;
    static final int SEARCHES_PER_ROUND = 100;

    private static final String NODE_PREFIX = "n";

    private RoleRotation() {
    }

    /** The roles of the worker of {@code node}, {@code n1} to {@code n4}, in {@code round}. */
    static List<String> rolesOf(String node, int round) {
        int position = Integer.parseInt(node.substring(NODE_PREFIX.length()));
        return ASSIGNMENTS.get(Math.floorMod(position - 1 + round, ROUNDS));
    }

    /** The books of {@code round}: positions {@code 100r + 1} to {@code 100r + 100} of tranche 1. */
    static List<Integer> booksOf(List<Integer> tranche1, int round) {
        return tranche1.subList(BOOKS_PER_ROUND * round, BOOKS_PER_ROUND * (round + 1));
    }

    /** The books {@code PUBLISHED} once {@code round} ends, since the deployment seeds none. */
    static int publishedAfter(int round) {
        return BOOKS_PER_ROUND * (round + 1);
    }
}
