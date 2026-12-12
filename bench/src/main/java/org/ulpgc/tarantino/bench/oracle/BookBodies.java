package org.ulpgc.tarantino.bench.oracle;

/** The body of each book of the corpus, as the crawler splits it from its text (SPEC §4.5 and §9). */
@FunctionalInterface
public interface BookBodies {

    String body(int bookId);
}
