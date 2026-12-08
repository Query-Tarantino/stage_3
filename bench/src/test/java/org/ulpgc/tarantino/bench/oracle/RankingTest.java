package org.ulpgc.tarantino.bench.oracle;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RankingTest {

    private static final Map<String, Map<Integer, Integer>> POSTINGS = Map.of(
            "whale", Map.of(2701, 1200, 15, 3, 84, 3),
            "sea", Map.of(2701, 400, 15, 9, 84, 9, 11, 1),
            "love", Map.of(1342, 90));

    @Test
    void ordersBooksThatHoldEveryTermByDescendingScoreAndThenAscendingId() {
        assertEquals(List.of(2701, 15, 84), Ranking.rank(List.of("whale", "sea"), POSTINGS, 10));
    }

    @Test
    void scoresEachTermByItsFrequencyAndHowFewBooksHoldIt() {
        assertEquals(List.of(1342), Ranking.rank(List.of("love"), POSTINGS, 10));
        assertEquals(List.of(2701, 15, 84, 11), Ranking.rank(List.of("sea"), POSTINGS, 10));
    }

    @Test
    void answersNothingWhenATermIsInNoBookOrTheCorpusIsEmpty() {
        assertEquals(List.of(), Ranking.rank(List.of("whale", "pyromaniac"), POSTINGS, 10));
        assertEquals(List.of(), Ranking.rank(List.of("whale", "love"), POSTINGS, 10));
        assertEquals(List.of(), Ranking.rank(List.of(), POSTINGS, 10));
        assertEquals(List.of(), Ranking.rank(List.of("whale"), POSTINGS, 0));
    }
}
