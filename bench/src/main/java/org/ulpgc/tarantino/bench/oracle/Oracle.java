package org.ulpgc.tarantino.bench.oracle;

import org.ulpgc.tarantino.bench.corpus.Sha256;
import org.ulpgc.tarantino.common.terms.Tokenizer;

import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Computes the expected results of SPEC §9 from the bodies of the corpus, with the {@code common} tokenizer and the
 * ranking of §7 and with neither design, in two passes over the books: the first counts in how many books of the
 * corpus and of each tranche every term is, and keeps the postings of the query terms; the second keeps the postings
 * of the probes in tranche 1 and finds the rarest term of each book of tranche 2.
 */
public final class Oracle {

    static final int PROBES = 20;
    static final int PROBE_PAGE = 20;
    static final int FEWEST_PROBE_BOOKS = 3;
    static final int MOST_PROBE_BOOKS = 50;

    private static final int CORPUS = 0;
    private static final int TRANCHE1 = 1;
    private static final int TRANCHE2 = 2;
    private static final int COUNTS = 3;

    private final Tokenizer tokenizer;
    private final BookBodies bodies;

    public Oracle(Tokenizer tokenizer, BookBodies bodies) {
        this.tokenizer = tokenizer;
        this.bodies = bodies;
    }

    public ExpectedResults compute(OracleWorkload workload) {
        Set<String> queryTerms = workload.queries().stream().flatMap(query -> tokenizer.distinctTerms(query).stream()).collect(Collectors.toSet());
        Map<String, int[]> booksPerTerm = new HashMap<>();
        Map<String, Map<Integer, Integer>> queryPostings = new HashMap<>();
        workload.corpus().forEach(bookId -> count(bookId, workload, queryTerms, booksPerTerm, queryPostings));
        List<String> probeTerms = probeTerms(booksPerTerm);
        Map<String, Map<Integer, Integer>> probePostings = new HashMap<>();
        SortedMap<Integer, BookTerm> bookTerms = new TreeMap<>();
        workload.corpus().forEach(bookId -> revisit(bookId, workload, probeTerms, booksPerTerm, probePostings, bookTerms));
        return new ExpectedResults(answers(workload.queries(), queryPostings, Set.copyOf(workload.corpus())),
                answers(workload.queries(), queryPostings, workload.tranche1()),
                answers(workload.queries(), queryPostings, workload.sample()),
                probes(probeTerms, probePostings, workload.tranche1().size()), bookTerms);
    }

    private void count(int bookId, OracleWorkload workload, Set<String> queryTerms, Map<String, int[]> booksPerTerm,
                       Map<String, Map<Integer, Integer>> queryPostings) {
        Map<String, Integer> frequencies = tokenizer.frequencies(bodies.body(bookId));
        frequencies.keySet().forEach(term -> {
            int[] books = booksPerTerm.computeIfAbsent(term, key -> new int[COUNTS]);
            books[CORPUS]++;
            books[TRANCHE1] += workload.tranche1().contains(bookId) ? 1 : 0;
            books[TRANCHE2] += workload.tranche2().contains(bookId) ? 1 : 0;
        });
        queryTerms.stream().filter(frequencies::containsKey)
                .forEach(term -> queryPostings.computeIfAbsent(term, key -> new HashMap<>()).put(bookId, frequencies.get(term)));
    }

    private void revisit(int bookId, OracleWorkload workload, List<String> probeTerms, Map<String, int[]> booksPerTerm,
                         Map<String, Map<Integer, Integer>> probePostings, SortedMap<Integer, BookTerm> bookTerms) {
        boolean inTranche1 = workload.tranche1().contains(bookId);
        boolean inTranche2 = workload.tranche2().contains(bookId);
        if (!inTranche1 && !inTranche2) {
            return;
        }
        Map<String, Integer> frequencies = tokenizer.frequencies(bodies.body(bookId));
        if (inTranche1) {
            probeTerms.stream().filter(frequencies::containsKey)
                    .forEach(term -> probePostings.computeIfAbsent(term, key -> new HashMap<>()).put(bookId, frequencies.get(term)));
        }
        if (inTranche2) {
            frequencies.keySet().stream()
                    .min(Comparator.comparingInt((String term) -> booksPerTerm.get(term)[CORPUS]).thenComparing(term -> term))
                    .ifPresent(term -> bookTerms.put(bookId, new BookTerm(term, booksPerTerm.get(term)[CORPUS])));
        }
    }

    /** The terms in 3 to 50 books of tranche 1 and in none of tranche 2, the 20 with the lowest SHA-256 (SPEC §8.4). */
    private static List<String> probeTerms(Map<String, int[]> booksPerTerm) {
        return booksPerTerm.entrySet().stream()
                .filter(term -> term.getValue()[TRANCHE2] == 0)
                .filter(term -> term.getValue()[TRANCHE1] >= FEWEST_PROBE_BOOKS && term.getValue()[TRANCHE1] <= MOST_PROBE_BOOKS)
                .map(Map.Entry::getKey)
                .sorted(Comparator.comparing((String term) -> Sha256.hex(term.getBytes(StandardCharsets.UTF_8))))
                .limit(PROBES)
                .toList();
    }

    private List<ExpectedAnswer> answers(List<String> queries, Map<String, Map<Integer, Integer>> postings, Set<Integer> books) {
        Map<String, Map<Integer, Integer>> postingsInBooks = postings.entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, term -> term.getValue().entrySet().stream()
                        .filter(book -> books.contains(book.getKey()))
                        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue))));
        return queries.stream()
                .map(query -> answer(query, Ranking.rank(tokenizer.distinctTerms(query), postingsInBooks, books.size())))
                .toList();
    }

    /** Each probe with its {@code total} and its first page of 20 books (SPEC §9). */
    private static List<ExpectedAnswer> probes(List<String> probeTerms, Map<String, Map<Integer, Integer>> postings, int books) {
        return probeTerms.stream()
                .map(term -> firstPage(term, Ranking.rank(List.of(term), postings, books)))
                .toList();
    }

    private static ExpectedAnswer firstPage(String term, List<Integer> ranked) {
        return new ExpectedAnswer(term, ranked.size(), ranked.subList(0, Math.min(PROBE_PAGE, ranked.size())));
    }

    private static ExpectedAnswer answer(String query, List<Integer> ranked) {
        return new ExpectedAnswer(query, ranked.size(), ranked);
    }
}
