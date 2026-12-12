package org.ulpgc.tarantino.query.adapters.http;

import io.javalin.Javalin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.config.IndexDesign;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.config.TarantinoService;
import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.http.SearchHeaders;
import org.ulpgc.tarantino.common.http.TarantinoServer;
import org.ulpgc.tarantino.common.model.IndexVersion;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.operations.SnapshotLog;
import org.ulpgc.tarantino.common.terms.Tokenizer;
import org.ulpgc.tarantino.query.commands.QueryRole;
import org.ulpgc.tarantino.query.commands.SearchCommand;
import org.ulpgc.tarantino.query.commands.SnapshotRefresher;
import org.ulpgc.tarantino.query.model.BookDetails;
import org.ulpgc.tarantino.query.model.PostingsFetch;
import org.ulpgc.tarantino.query.model.SearchContext;
import org.ulpgc.tarantino.query.model.SearchResult;
import org.ulpgc.tarantino.query.model.Snapshot.BookFilter;
import org.ulpgc.tarantino.query.model.TermPostings;
import org.ulpgc.tarantino.query.ports.GridHealth;
import org.ulpgc.tarantino.query.ports.MetadataReader;
import org.ulpgc.tarantino.query.ports.PostingsReader;
import org.ulpgc.tarantino.query.ports.PublishedBatches;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchRoutesTest {
    private static final String BATCH = "6716f0c2a1b2c3d4e5f60718";
    private static final List<TermPostings> POSTINGS = List.of(
            new TermPostings("pride", List.of(84, 1342), List.of(6, 55)),
            new TermPostings("prejudice", List.of(1342), List.of(11)));
    private static final PublishedBatches ONE_BATCH = new PublishedBatches() {
        @Override
        public int currentGeneration() {
            return 1;
        }

        @Override
        public List<String> publishedBatchIds(int generation) {
            return List.of(BATCH);
        }

        @Override
        public Map<String, List<Integer>> bookIds(int generation, Collection<String> batchIds) {
            return Map.of(BATCH, List.of(1342, 84));
        }
    };
    private static final Duration READY_WITHIN = Duration.ofSeconds(5);
    private static final Duration READY_POLL = Duration.ofMillis(15);
    private static final MetadataReader FAKE_METADATA = new MetadataReader() {
        @Override
        public List<SearchResult> results(int generation, Collection<Integer> bookIds) {
            return List.of(new SearchResult(1342, "Pride and Prejudice", "Jane Austen", "en", 1998));
        }

        @Override
        public Optional<BookDetails> bookDetails(int generation, int bookId) {
            if (bookId == 1342) {
                return Optional.of(new BookDetails(
                        1342, "Pride and Prejudice", "Jane Austen", "en", List.of("en"), 1998, null));
            }
            return Optional.empty();
        }

        @Override
        public Map<Integer, BookFilter> filters(int generation, Collection<Integer> bookIds) {
            return Map.of(
                    1342, new BookFilter(List.of("jane", "austen"), List.of("en"), 1998),
                    84, new BookFilter(List.of("mary", "shelley"), List.of("en"), 1818));
        }

        @Override
        public Set<Integer> matchingBookIds(
                int generation, Collection<String> authorTerms, String language, Integer year) {
            return Set.of(1342);
        }
    };

    private final HttpClient client = HttpClient.newHttpClient();
    private final SnapshotRefresher snapshots = new SnapshotRefresher(ONE_BATCH, FAKE_METADATA, GridHealth.NONE,
            new SnapshotLog(new WorkerIdentity("n1-w1", "n1")), Clock.systemUTC());
    private Javalin app;
    private QueryRole role;

    @AfterEach
    void stop() {
        role.stop();
        app.stop();
        client.close();
    }

    @Test
    void answersUnavailableUntilThereIsASnapshot() throws IOException, InterruptedException {
        startWithRole(defaultPostingsReader());
        HttpResponse<String> response = get("/search?q=pride");
        assertEquals(503, response.statusCode());
        assertEquals("application/problem+json", response.headers().firstValue("Content-Type").orElseThrow());
    }

    @Test
    void answersTheSearchOfTheSnapshotInSnakeCase() throws IOException, InterruptedException {
        startServing();
        HttpResponse<String> response = get("/search?q=pride%20prejudice");
        assertEquals(200, response.statusCode());
        assertEquals("{\"query\":\"pride prejudice\",\"filters\":{},\"total\":1,\"offset\":0,\"limit\":20,\"results\":"
                + "[{\"book_id\":1342,\"title\":\"Pride and Prejudice\",\"author\":\"Jane Austen\",\"language\":\"en\",\"year\":1998}]}",
                response.body());
    }

    @Test
    void answersSearchWithFilters() throws IOException, InterruptedException {
        startServing();
        HttpResponse<String> response = get("/search?q=pride&author=Austen&language=en&year=1998");
        assertEquals(200, response.statusCode());
        assertTrue(response.body().contains("\"filters\":{\"author\":\"Austen\",\"language\":\"en\",\"year\":1998}"));
    }

    @Test
    void answersBookDetailsWhenFoundInSnapshot() throws IOException, InterruptedException {
        startServing();
        HttpResponse<String> response = get("/books/1342");
        assertEquals(200, response.statusCode());
        assertEquals("{\"book_id\":1342,\"title\":\"Pride and Prejudice\",\"author\":\"Jane Austen\",\"language\":\"en\","
                + "\"languages\":[\"en\"],\"year\":1998,\"original_year\":null}", response.body());
    }

    @Test
    void answersNotFoundWhenBookIsNotInSnapshot() throws IOException, InterruptedException {
        startServing();
        HttpResponse<String> response = get("/books/999");
        assertEquals(404, response.statusCode());
    }

    @Test
    void rejectsInvalidBookId() throws IOException, InterruptedException {
        startServing();
        assertEquals(400, get("/books/0").statusCode());
        assertEquals(400, get("/books/-1").statusCode());
        assertEquals(400, get("/books/-5").statusCode());
        assertEquals(400, get("/books/01").statusCode());
        assertEquals(400, get("/books/abc").statusCode());
        assertEquals(400, get("/books/2147483648").statusCode());
        assertEquals(400, get("/books/1e3").statusCode());
        assertEquals(400, get("/books/99999999999999999999").statusCode());
    }

    @Test
    void answersFilterSummary() throws IOException, InterruptedException {
        startServing();
        HttpResponse<String> response = get("/search/filters");
        assertEquals(200, response.statusCode());
        assertEquals("{\"languages\":[{\"code\":\"en\",\"name\":\"English\",\"books\":2}],\"years\":{\"min\":1818,\"max\":1998},\"total_books\":2}",
                response.body());
    }

    @Test
    void validatesTheParametersBeforeLookingAtTheSnapshot() throws IOException, InterruptedException {
        startWithRole(defaultPostingsReader());
        assertEquals(400, get("/search?q=").statusCode());
        assertEquals(400, get("/search?q=pride&limit=101").statusCode());
    }

    @Test
    void setsCorsHeaderFromConfig() throws IOException, InterruptedException {
        startServing();
        HttpResponse<String> response = get("/search?q=pride");
        assertEquals(200, response.statusCode());
        assertEquals("*", response.headers().firstValue("Access-Control-Allow-Origin").orElseThrow());
    }

    @Test
    void handlesOptionsPreflight() throws IOException, InterruptedException {
        startWithRole(defaultPostingsReader());
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + app.port() + "/search"))
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        assertEquals("*", response.headers().firstValue("Access-Control-Allow-Origin").orElseThrow());
        assertEquals("GET, OPTIONS", response.headers().firstValue("Access-Control-Allow-Methods").orElseThrow());
        assertEquals("*", response.headers().firstValue("Access-Control-Allow-Headers").orElseThrow());
    }

    @Test
    void enforcesQueryRoleReadinessAndServesReadyEndpoint() throws IOException, InterruptedException {
        QueryRole role = startWithRole(defaultPostingsReader());

        HttpResponse<String> readyBeforeStart = get("/ready/query");
        assertEquals(503, readyBeforeStart.statusCode());
        assertTrue(readyBeforeStart.headers().firstValue("Content-Type").orElseThrow().startsWith("application/json"));
        assertTrue(readyBeforeStart.body().contains("\"ready\":false"));
        assertTrue(readyBeforeStart.body().contains("role_not_active"));

        HttpResponse<String> searchWhileStopped = get("/search?q=pride");
        assertEquals(503, searchWhileStopped.statusCode());
        assertEquals("application/problem+json", searchWhileStopped.headers().firstValue("Content-Type").orElseThrow());
        assertTrue(searchWhileStopped.body().contains("NOT_READY"));
        assertTrue(searchWhileStopped.headers().firstValue(SearchHeaders.INDEX_VERSION).isEmpty());
        assertTrue(searchWhileStopped.headers().firstValue(SearchHeaders.COMPUTED_BY).isEmpty());

        role.start();
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!role.readiness().ready() && System.nanoTime() < deadline) {
            Thread.sleep(15L);
        }

        HttpResponse<String> readyAfterStart = get("/ready/query");
        assertEquals(200, readyAfterStart.statusCode());
        assertTrue(readyAfterStart.body().contains("\"ready\":true"));
        assertTrue(readyAfterStart.body().contains("\"worker_id\":\"n1-w1\""));
        assertTrue(readyAfterStart.body().contains("\"node\":\"n1\""));
        assertTrue(readyAfterStart.body().contains("\"design\":\"local\""));

        role.stop();
        long stopDeadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (role.state() != org.ulpgc.tarantino.common.roles.RoleState.STOPPED && System.nanoTime() < stopDeadline) {
            Thread.sleep(15L);
        }
    }

    @Test
    void setsRequiredSearchHeadersAndEmitsComputedByOnlyOnTracedSuccess() throws IOException, InterruptedException {
        QueryRole role = startWithRole(defaultPostingsReader());
        role.start();
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!role.readiness().ready() && System.nanoTime() < deadline) {
            Thread.sleep(15L);
        }
        String expectedVersion = IndexVersion.of(1, List.of(BATCH));

        HttpResponse<String> untraced = get("/search?q=pride", Map.of(SearchHeaders.REQUEST_ID, "req-123"));
        assertEquals(200, untraced.statusCode());
        assertEquals("req-123", untraced.headers().firstValue(SearchHeaders.REQUEST_ID).orElseThrow());
        assertEquals("n1-w1", untraced.headers().firstValue(SearchHeaders.WORKER).orElseThrow());
        assertEquals("n1", untraced.headers().firstValue(SearchHeaders.NODE).orElseThrow());
        assertEquals(expectedVersion, untraced.headers().firstValue(SearchHeaders.INDEX_VERSION).orElseThrow());
        assertTrue(untraced.headers().firstValue(SearchHeaders.COMPUTED_BY).isEmpty());

        HttpResponse<String> traced = get("/search?q=pride", Map.of(SearchHeaders.TRACE, SearchHeaders.TRACED));
        assertEquals(200, traced.statusCode());
        assertFalse(traced.headers().firstValue(SearchHeaders.REQUEST_ID).orElse("").isBlank());
        assertEquals("n1-w1", traced.headers().firstValue(SearchHeaders.COMPUTED_BY).orElseThrow());

        HttpResponse<String> tracedBook = get("/books/1342", Map.of(SearchHeaders.TRACE, SearchHeaders.TRACED));
        assertEquals(200, tracedBook.statusCode());
        assertEquals(expectedVersion, tracedBook.headers().firstValue(SearchHeaders.INDEX_VERSION).orElseThrow());
        assertEquals("n1-w1", tracedBook.headers().firstValue(SearchHeaders.COMPUTED_BY).orElseThrow());

        HttpResponse<String> tracedNotFound = get("/books/999", Map.of(SearchHeaders.TRACE, SearchHeaders.TRACED));
        assertEquals(404, tracedNotFound.statusCode());
        assertEquals(expectedVersion, tracedNotFound.headers().firstValue(SearchHeaders.INDEX_VERSION).orElseThrow());
        assertTrue(tracedNotFound.headers().firstValue(SearchHeaders.COMPUTED_BY).isEmpty());

        HttpResponse<String> tracedBadParam = get("/search?q=", Map.of(SearchHeaders.TRACE, SearchHeaders.TRACED));
        assertEquals(400, tracedBadParam.statusCode());
        assertTrue(tracedBadParam.headers().firstValue(SearchHeaders.COMPUTED_BY).isEmpty());

        HttpResponse<String> tracedFilters = get("/search/filters", Map.of(SearchHeaders.TRACE, SearchHeaders.TRACED));
        assertEquals(200, tracedFilters.statusCode());
        assertEquals(expectedVersion, tracedFilters.headers().firstValue(SearchHeaders.INDEX_VERSION).orElseThrow());
        assertEquals("n1-w1", tracedFilters.headers().firstValue(SearchHeaders.COMPUTED_BY).orElseThrow());

        role.stop();
        long stopDeadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (role.state() != org.ulpgc.tarantino.common.roles.RoleState.STOPPED && System.nanoTime() < stopDeadline) {
            Thread.sleep(15L);
        }
    }

    @Test
    void returnsDependencyUnavailableWhenPostingsReaderFails() throws IOException, InterruptedException {
        PostingsReader failingReader = (generation, terms, batchIds) -> {
            throw new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE, "Grid postings timed out");
        };
        QueryRole role = startWithRole(failingReader);
        role.start();
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!role.readiness().ready() && System.nanoTime() < deadline) {
            Thread.sleep(15L);
        }

        HttpResponse<String> response = get("/search?q=pride", Map.of(SearchHeaders.TRACE, SearchHeaders.TRACED));
        assertEquals(503, response.statusCode());
        assertEquals("application/problem+json", response.headers().firstValue("Content-Type").orElseThrow());
        assertTrue(response.body().contains("DEPENDENCY_UNAVAILABLE"));
        assertTrue(response.headers().firstValue(SearchHeaders.INDEX_VERSION).isEmpty());
        assertTrue(response.headers().firstValue(SearchHeaders.COMPUTED_BY).isEmpty());

        role.stop();
        long stopDeadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (role.state() != org.ulpgc.tarantino.common.roles.RoleState.STOPPED && System.nanoTime() < stopDeadline) {
            Thread.sleep(15L);
        }
    }

    @Test
    void returnsDependencyUnavailableWhenBookInSnapshotHasMissingMetadata() throws IOException, InterruptedException {
        QueryRole role = startWithRole(defaultPostingsReader());
        role.start();
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!role.readiness().ready() && System.nanoTime() < deadline) {
            Thread.sleep(15L);
        }

        HttpResponse<String> response = get("/books/84", Map.of(SearchHeaders.TRACE, SearchHeaders.TRACED));
        assertEquals(503, response.statusCode());
        assertEquals("application/problem+json", response.headers().firstValue("Content-Type").orElseThrow());
        assertTrue(response.body().contains("DEPENDENCY_UNAVAILABLE"));
        assertTrue(response.headers().firstValue("Retry-After").isPresent());
        assertTrue(response.headers().firstValue(SearchHeaders.INDEX_VERSION).isEmpty());
        assertTrue(response.headers().firstValue(SearchHeaders.COMPUTED_BY).isEmpty());

        role.stop();
        long stopDeadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (role.state() != org.ulpgc.tarantino.common.roles.RoleState.STOPPED && System.nanoTime() < stopDeadline) {
            Thread.sleep(15L);
        }
    }

    @Test
    void emitsDistinctSortedComputedByForGridAndOmitsItOnPartialFailure() throws IOException, InterruptedException {
        PostingsReader gridReader = new PostingsReader() {
            @Override
            public List<TermPostings> postings(int generation, Collection<String> terms, Collection<String> batchIds) {
                return List.of();
            }

            @Override
            public PostingsFetch fetch(
                    int generation, Collection<String> terms, Collection<String> batchIds, SearchContext context) {
                if (terms.contains("fail")) {
                    throw new ProblemException(ProblemCode.DEPENDENCY_UNAVAILABLE, "Partial grid postings failure");
                }
                List<TermPostings> matched = POSTINGS.stream().filter(p -> terms.contains(p.term())).toList();
                return new PostingsFetch(matched, List.of("n3-w1", "n1-w1", "n3-w1"));
            }
        };
        QueryRole role = startWithRole(gridReader);
        role.start();
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!role.readiness().ready() && System.nanoTime() < deadline) {
            Thread.sleep(15L);
        }

        HttpResponse<String> distinctSorted = get(
                "/search?q=pride%20prejudice", Map.of(SearchHeaders.TRACE, SearchHeaders.TRACED));
        assertEquals(200, distinctSorted.statusCode());
        assertEquals("n1-w1,n3-w1", distinctSorted.headers().firstValue(SearchHeaders.COMPUTED_BY).orElseThrow());

        HttpResponse<String> noTasks = get(
                "/search?q=pride&author=Unknown", Map.of(SearchHeaders.TRACE, SearchHeaders.TRACED));
        assertEquals(200, noTasks.statusCode());
        assertEquals("n1-w1", noTasks.headers().firstValue(SearchHeaders.COMPUTED_BY).orElseThrow());

        HttpResponse<String> partialFailure = get(
                "/search?q=pride%20fail", Map.of(SearchHeaders.TRACE, SearchHeaders.TRACED));
        assertEquals(503, partialFailure.statusCode());
        assertTrue(partialFailure.headers().firstValue(SearchHeaders.COMPUTED_BY).isEmpty());
        assertTrue(partialFailure.headers().firstValue(SearchHeaders.INDEX_VERSION).isEmpty());

        role.stop();
        long stopDeadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (role.state() != org.ulpgc.tarantino.common.roles.RoleState.STOPPED && System.nanoTime() < stopDeadline) {
            Thread.sleep(15L);
        }
    }

    private QueryRole startWithRole(PostingsReader postingsReader) throws IOException {
        Tokenizer tokenizer = new Tokenizer(Set.of());
        SearchCommand search = new SearchCommand(postingsReader, FAKE_METADATA, tokenizer);
        QueryRole role = new QueryRole(
                new WorkerIdentity("n1-w1", "n1"),
                IndexDesign.LOCAL,
                Duration.ofMillis(40),
                Duration.ofSeconds(10),
                snapshots,
                search,
                FAKE_METADATA,
                listener -> { }, UnaryOperator.identity());
        TarantinoConfig config = TarantinoConfig.from(Map.of(
                "TARANTINO_PORT", String.valueOf(freePort()),
                "TARANTINO_CORS_ORIGIN", "*"), TarantinoService.QUERY);
        app = TarantinoServer.start(config, List.of(), new SearchRoutes(role, tokenizer, "*")::register);
        this.role = role;
        return role;
    }

    private static PostingsReader defaultPostingsReader() {
        return (generation, terms, batchIds) -> POSTINGS.stream()
                .filter(posting -> terms.contains(posting.term()))
                .toList();
    }

    private void startServing() throws IOException, InterruptedException {
        QueryRole serving = startWithRole(defaultPostingsReader());
        serving.start();
        long deadline = System.nanoTime() + READY_WITHIN.toNanos();
        while (!serving.readiness().ready() && System.nanoTime() < deadline) {
            Thread.sleep(READY_POLL);
        }
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        return get(path, Map.of());
    }

    private HttpResponse<String> get(String path, Map<String, String> headers) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + app.port() + path));
        headers.forEach(builder::header);
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }
}