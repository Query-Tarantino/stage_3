package org.ulpgc.tarantino.bench.roles;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RoleRotationTest {

    private static final List<String> NODES = List.of("n1", "n2", "n3", "n4");

    @Test
    void givesEachRoleToOneWorkerPerRoundAndEachWorkerEveryRoleOnce() {
        assertEquals(List.of(List.of("crawler"), List.of("indexer"), List.of("query"), List.of()),
                NODES.stream().map(node -> RoleRotation.rolesOf(node, 0)).toList());
        assertEquals(List.of("indexer"), RoleRotation.rolesOf("n1", 1));
        assertEquals(List.of(), RoleRotation.rolesOf("n2", 2));
        IntStream.range(0, RoleRotation.ROUNDS).forEach(round -> assertEquals(Set.copyOf(RoleRotation.ASSIGNMENTS),
                new HashSet<>(NODES.stream().map(node -> RoleRotation.rolesOf(node, round)).toList())));
        NODES.forEach(node -> assertEquals(Set.copyOf(RoleRotation.ASSIGNMENTS),
                new HashSet<>(IntStream.range(0, RoleRotation.ROUNDS).mapToObj(round -> RoleRotation.rolesOf(node, round)).toList())));
    }

    @Test
    void takesTheHundredBooksOfTheRoundInTrancheOrder() {
        List<Integer> tranche1 = IntStream.rangeClosed(1, 400).map(position -> 1000 + position).boxed().toList();

        assertEquals(1101, RoleRotation.booksOf(tranche1, 1).getFirst());
        assertEquals(1200, RoleRotation.booksOf(tranche1, 1).getLast());
        assertEquals(400, RoleRotation.publishedAfter(3));
    }
}
