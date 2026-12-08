package org.ulpgc.tarantino.bench.oracle;

/** A book's term in the fewest books of the corpus, and in how many books it is (SPEC §9). */
public record BookTerm(String term, int books) {
}
