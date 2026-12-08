package org.ulpgc.tarantino.query.commands;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.terms.Tokenizer;
import org.ulpgc.tarantino.query.model.PostingsFetch;
import org.ulpgc.tarantino.query.model.SearchContext;
import org.ulpgc.tarantino.query.model.SearchOutcome;
import org.ulpgc.tarantino.query.model.SearchQuery;
import org.ulpgc.tarantino.query.model.SearchResponse;
import org.ulpgc.tarantino.query.model.SearchResult;
import org.ulpgc.tarantino.query.model.Snapshot;
import org.ulpgc.tarantino.query.model.Snapshot.BookFilter;
import org.ulpgc.tarantino.query.model.TermPostings;
import org.ulpgc.tarantino.query.ports.MetadataReader;
import org.ulpgc.tarantino.query.ports.PostingsReader;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SearchCommandTest {

    private static final Snapshot SNAPSHOT = Snapshot.empty(1).with(
            Map.of("a", List.of(1342, 84), "b", List.of(345, 11)),
            Map.of(
                    1342, new BookFilter(List.of("jane", "austen"), List.of("en"), 1998),
                    84, new BookFilter(List.of("mary", "shelley"), List.of("en", "fr"), 1818),
                    345, new BookFilter(List.of("bram", "stoker"), List.of("en"), 1897),
                    11, new BookFilter(List.of("lewis", "carroll"), List.of("en"), 1865)));
    private static final List<TermPostings> POSTINGS = List.of(
            new TermPostings("pride", List.of(84, 345, 1342), List.of(6, 6, 55)),
            new TermPostings("prejudice", List.of(84, 345, 1342), List.of(2, 2, 11)),
            new TermPostings("rabbit", List.of(11), List.of(40)));
    private static final MetadataReader IN_REVERSE_ORDER = (generation, bookIds) -> bookIds.stream()
            .sorted(Comparator.reverseOrder())
            .map(bookId -> new SearchResult(bookId, "Title " + bookId, null, "en", 1998))
            .toList();

    @Test
    void ranksByTfIdfAndBreaksTiesByAscendingBookId() {
        assertEquals(List.of(1342, 84, 345), ids(search(POSTINGS).execute(SNAPSHOT, query("Pride, prejudice!", 0, 20))));
    }

    @Test
    void countsEveryMatchButAnswersOnlyThePageInItsOrder() {
        SearchResponse response = search(POSTINGS).execute(SNAPSHOT, query("pride prejudice", 1, 1));

        assertEquals(3, response.total());
        assertEquals(List.of(new SearchResult(84, "Title 84", null, "en", 1998)), response.results());
        assertEquals(new SearchResponse("pride prejudice", Map.of(), 3, 1, 1, response.results()), response);
    }

    @Test
    void filtersSearchResultsInMemoryWithoutCallingMetadataReaderFilterQuery() {
        MetadataReader noFilterQueries = new MetadataReader() {
            @Override
            public List<SearchResult> results(int generation, Collection<Integer> bookIds) {
                return IN_REVERSE_ORDER.results(generation, bookIds);
            }

            @Override
            public Set<Integer> matchingBookIds(int generation, Collection<String> authorTerms, String language, Integer year) {
                throw new AssertionError("filters must run on the in-memory Snapshot");
            }
        };
        SearchCommand command = new SearchCommand(
                (generation, terms, batchIds) -> POSTINGS.stream().filter(posting -> terms.contains(posting.term())).toList(),
                noFilterQueries, new Tokenizer(Set.of("the", "and")));
        SearchQuery query = new SearchQuery("pride", "Austen", List.of("austen"), "en", 1998, 0, 20);

        SearchResponse response = command.execute(SNAPSHOT, query);

        assertEquals(1, response.total());
        assertEquals(List.of(1342), ids(response));
        assertEquals(Map.of("author", "Austen", "language", "en", "year", 1998), response.filters());
    }

    @Test
    void findsNothingWhenFiltersMatchNoBooksInTheSnapshot() {
        SearchQuery query = new SearchQuery("pride", "Unknown", List.of("unknown"), null, null, 0, 20);

        SearchResponse response = search(POSTINGS).execute(SNAPSHOT, query);

        assertEquals(0, response.total());
        assertEquals(List.of(), response.results());
    }

    @Test
    void returnsIndexVersionAndDistinctSortedComputedByWorkers() {
        PostingsReader gridStyleReader = new PostingsReader() {
            @Override
            public List<TermPostings> postings(int generation, Collection<String> terms, Collection<String> batchIds) {
                return List.of();
            }

            @Override
            public PostingsFetch fetch(
                    int generation, Collection<String> terms, Collection<String> batchIds, SearchContext context) {
                List<TermPostings> matched = POSTINGS.stream().filter(posting -> terms.contains(posting.term())).toList();
                return new PostingsFetch(matched, List.of("n2-w1", "n1-w1", "n2-w1"));
            }
        };
        SearchCommand command = new SearchCommand(gridStyleReader, IN_REVERSE_ORDER, new Tokenizer(Set.of()));

        SearchOutcome outcome = command.execute(
                SNAPSHOT, query("pride prejudice", 0, 20), new SearchContext("req-1", true), "n1-w1");

        assertEquals(SNAPSHOT.indexVersion(), outcome.indexVersion());
        assertEquals(List.of("n1-w1", "n2-w1"), outcome.computedBy());
        assertEquals(3, outcome.response().total());
    }

    @Test
    void findsNothingWhenATermHasNoBooks() {
        assertEquals(0, search(POSTINGS).execute(SNAPSHOT, query("pride unicorn", 0, 20)).total());
    }

    @Test
    void findsNothingWhenOnlyStopwordsAreLeft() {
        SearchResponse response = search(POSTINGS).execute(SNAPSHOT, query("the and", 0, 20));

        assertEquals(0, response.total());
        assertEquals(List.of(), response.results());
    }

    @Test
    void findsNothingInAnEmptySnapshot() {
        assertEquals(0, search(POSTINGS).execute(Snapshot.empty(1), query("pride", 0, 20)).total());
    }

    @Test
    void countsABookRepeatedWithinATermOnce() {
        List<TermPostings> repeated = List.of(
                new TermPostings("rabbit", List.of(11), List.of(40)),
                new TermPostings("rabbit", List.of(11, 84), List.of(40, 1)));

        assertEquals(List.of(11, 84), ids(search(repeated).execute(SNAPSHOT, query("rabbit", 0, 20))));
    }

    @Test
    void usesAnsweringWorkerWithoutSubmittingTasksWhenNoPostingsAreNeeded() {
        PostingsReader mustNotBeCalled = (generation, terms, batchIds) -> {
            throw new AssertionError("No postings tasks should run when search short-circuits");
        };
        SearchCommand command = new SearchCommand(mustNotBeCalled, IN_REVERSE_ORDER, new Tokenizer(Set.of("the", "and")));

        SearchOutcome stopwordsOnly = command.execute(
                SNAPSHOT, query("the and", 0, 20), new SearchContext("req-stop", true), "n2-w1");
        assertEquals(List.of("n2-w1"), stopwordsOnly.computedBy());
        assertEquals(0, stopwordsOnly.response().total());

        SearchOutcome emptySnapshot = command.execute(
                Snapshot.empty(1), query("pride", 0, 20), new SearchContext("req-empty", true), "n2-w1");
        assertEquals(List.of("n2-w1"), emptySnapshot.computedBy());
        assertEquals(0, emptySnapshot.response().total());

        SearchOutcome emptyFilter = command.execute(
                SNAPSHOT,
                new SearchQuery("pride", "Unknown", List.of("unknown"), null, null, 0, 20),
                new SearchContext("req-filter", true),
                "n2-w1");
        assertEquals(List.of("n2-w1"), emptyFilter.computedBy());
        assertEquals(0, emptyFilter.response().total());
    }

    private static SearchCommand search(List<TermPostings> postings) {
        return new SearchCommand((generation, terms, batchIds) -> postings.stream().filter(posting -> terms.contains(posting.term())).toList(),
                IN_REVERSE_ORDER, new Tokenizer(Set.of("the", "and")));
    }

    private static SearchQuery query(String q, int offset, int limit) {
        return new SearchQuery(q, offset, limit);
    }

    private static List<Integer> ids(SearchResponse response) {
        return response.results().stream().map(SearchResult::bookId).toList();
    }
}
