package org.ulpgc.tarantino.bench.freshness;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FreshnessProbeTest {

    private static final Duration POLL = Duration.ofMillis(1);
    private static final Duration GIVE_UP = Duration.ofMillis(300);
    private static final Duration WITHIN = Duration.ofSeconds(5);
    private static final Duration LAST_POLLS = Duration.ofMillis(50);
    private static final FreshnessBook BOOK = new FreshnessBook(1342, "elizabeth");
    private static final Backend FIRST = backend("n1-w1");
    private static final Backend SECOND = backend("n2-w1");
    private static final Backend UNREADY = backend("n3-w1");

    @Test
    void timesEveryEligibleBackendFromTheAcknowledgedUpdateToItsFirstCorrectAnswer() {
        StubCluster cluster = new StubCluster(3, Map.of(FIRST, 2, SECOND, 5));

        List<FreshnessRow> rows = assertTimeoutPreemptively(WITHIN, () -> probe(cluster).measure(BOOK));

        assertEquals(List.of(FIRST, SECOND), rows.stream().map(FreshnessRow::backend).toList());
        assertTrue(rows.stream().allMatch(FreshnessRow::visible));
        assertEquals(1, rows.stream().map(FreshnessRow::acknowledgedAt).distinct().count());
        assertFalse(cluster.searchedBy.contains(UNREADY));
        assertEquals(List.of("ingest 1342"), cluster.ingested);
    }

    @Test
    void aBackendThatNeverShowsTheBookGivesUpAfterTheUpdate() {
        StubCluster cluster = new StubCluster(1, Map.of(FIRST, 1));

        List<FreshnessRow> rows = assertTimeoutPreemptively(WITHIN, () -> probe(cluster).measure(BOOK));

        assertEquals(List.of(FreshnessRow.VISIBLE, FreshnessRow.NOT_VISIBLE), rows.stream().map(FreshnessRow::outcome).toList());
        assertTrue(Duration.between(rows.get(1).acknowledgedAt().orElseThrow(), cluster.lastSearch(SECOND)).compareTo(GIVE_UP.minus(LAST_POLLS)) >= 0);
    }

    @Test
    void anUpdateNeverAcknowledgedLeavesEveryBackendNotPublished() {
        StubCluster cluster = new StubCluster(Integer.MAX_VALUE, Map.of(FIRST, 1, SECOND, 1));

        List<FreshnessRow> rows = assertTimeoutPreemptively(WITHIN, () -> probe(cluster).measure(BOOK));

        assertTrue(rows.stream().allMatch(row -> FreshnessRow.NOT_PUBLISHED.equals(row.outcome())));
    }

    @Test
    void aRefusedIngestStopsThePollersInsteadOfWaitingForThem() {
        StubCluster cluster = new StubCluster(1, Map.of()) {
            @Override
            public void ingest(int bookId) {
                throw new IllegalStateException("503");
            }
        };

        assertTimeoutPreemptively(WITHIN, () -> assertThrows(IllegalStateException.class, () -> probe(cluster).measure(BOOK)));
    }

    private static FreshnessProbe probe(FreshnessCluster cluster) {
        return new FreshnessProbe(cluster, Clock.systemUTC(), POLL, GIVE_UP);
    }

    private static Backend backend(String workerId) {
        return new Backend(workerId, workerId.substring(0, 2), URI.create("http://" + workerId + ":7000"));
    }

    /** Publishes the book on a given status poll and shows it at each backend on a given search after that. */
    private static class StubCluster implements FreshnessCluster {

        final List<String> ingested = new CopyOnWriteArrayList<>();
        final List<Backend> searchedBy = new CopyOnWriteArrayList<>();
        private final Map<Backend, Instant> lastSearches = new ConcurrentHashMap<>();
        private final int publishedOnPoll;
        private final Map<Backend, Integer> shownOnSearchAfterUpdate;
        private final AtomicInteger statusPolls = new AtomicInteger();
        private final Map<Backend, AtomicInteger> searchesAfterUpdate = Map.of(FIRST, new AtomicInteger(), SECOND, new AtomicInteger());

        StubCluster(int publishedOnPoll, Map<Backend, Integer> shownOnSearchAfterUpdate) {
            this.publishedOnPoll = publishedOnPoll;
            this.shownOnSearchAfterUpdate = shownOnSearchAfterUpdate;
        }

        @Override
        public List<Backend> workers() {
            return List.of(FIRST, SECOND, UNREADY);
        }

        @Override
        public boolean ready(Backend backend) {
            return Set.of(FIRST, SECOND).contains(backend);
        }

        @Override
        public void ingest(int bookId) {
            ingested.add("ingest " + bookId);
        }

        @Override
        public boolean published(int bookId) {
            return statusPolls.incrementAndGet() >= publishedOnPoll;
        }

        @Override
        public boolean shows(Backend backend, String term, int bookId) {
            searchedBy.add(backend);
            lastSearches.put(backend, Instant.now());
            if (statusPolls.get() < publishedOnPoll || !shownOnSearchAfterUpdate.containsKey(backend)) {
                return false;
            }
            return searchesAfterUpdate.get(backend).incrementAndGet() >= shownOnSearchAfterUpdate.get(backend);
        }

        Instant lastSearch(Backend backend) {
            return lastSearches.get(backend);
        }
    }
}
