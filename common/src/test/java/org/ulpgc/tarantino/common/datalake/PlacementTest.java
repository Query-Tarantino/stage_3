package org.ulpgc.tarantino.common.datalake;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlacementTest {

    private static final List<String> NODES = List.of("n1", "n2", "n3", "n4");
    private static final int CORPUS_BOOKS = 2800;
    private static final long EVEN_SHARE = CORPUS_BOOKS / 4;
    private static final long TOLERANCE = EVEN_SHARE / 10;

    @Test
    void ordersTheNodesByTheDescendingDigestOfTheBookAndTheNode() {
        assertEquals(List.of("n3", "n1", "n2", "n4"), Placement.order(1342, NODES));
    }

    @Test
    void givesTheSameOrderWhateverOrderTheNodesComeIn() {
        assertEquals(Placement.order(1342, NODES), Placement.order(1342, List.of("n4", "n2", "n1", "n3")));
    }

    @Test
    void givesEachNodeOfFourAnEvenShareOfTheFirstCopies() {
        Map<String, Long> firsts = IntStream.rangeClosed(1, CORPUS_BOOKS)
                .mapToObj(bookId -> Placement.order(bookId, NODES).getFirst())
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));

        assertEquals(NODES.size(), firsts.size());
        firsts.values().forEach(count -> assertTrue(Math.abs(count - EVEN_SHARE) <= TOLERANCE, "first copies: " + firsts));
    }
}
