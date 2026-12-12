package org.ulpgc.tarantino.bench.oracle;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Steps 6 and 7 of a search (SPEC §7), with neither design: the books that hold every term, scored with the sum of
 * {@code (1 + ln tf) × ln(N / df)} over the terms in query order, by descending score and ascending {@code book_id}.
 */
final class Ranking {

    private static final double NO_SCORE = 0.0;

    private Ranking() {
    }

    /**
     * The ordered answer to {@code terms}, distinct and in query order, over a corpus of {@code books} books whose
     * postings, term to book to {@code tf}, are {@code postings}; empty when a term is in no book.
     */
    static List<Integer> rank(List<String> terms, Map<String, Map<Integer, Integer>> postings, int books) {
        if (terms.isEmpty() || books == 0 || terms.stream().anyMatch(term -> postings.getOrDefault(term, Map.of()).isEmpty())) {
            return List.of();
        }
        Set<Integer> matching = terms.stream()
                .map(postings::get)
                .sorted(Comparator.comparingInt(Map::size))
                .map(Map::keySet)
                .reduce((intersection, next) -> intersection.stream().filter(next::contains).collect(Collectors.toSet()))
                .orElseThrow();
        Map<Integer, Double> scores = matching.stream()
                .collect(Collectors.toMap(bookId -> bookId, bookId -> score(bookId, terms, postings, books)));
        return matching.stream()
                .sorted(Comparator.comparing((Integer bookId) -> scores.get(bookId)).reversed().thenComparing(bookId -> bookId))
                .toList();
    }

    private static double score(int bookId, List<String> terms, Map<String, Map<Integer, Integer>> postings, int books) {
        double score = NO_SCORE;
        for (String term : terms) {
            Map<Integer, Integer> booksOfTerm = postings.get(term);
            score += (1 + Math.log(booksOfTerm.get(bookId))) * Math.log((double) books / booksOfTerm.size());
        }
        return score;
    }
}
