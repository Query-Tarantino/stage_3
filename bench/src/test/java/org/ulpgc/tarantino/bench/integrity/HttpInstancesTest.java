package org.ulpgc.tarantino.bench.integrity;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.bench.integrity.HttpInstances.IndexStatus;
import org.ulpgc.tarantino.bench.integrity.IndexReport.BookNotServed;
import org.ulpgc.tarantino.common.config.IndexDesign;
import org.ulpgc.tarantino.common.model.WorkerAddress;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class HttpInstancesTest {

    private static final String LOOPBACK = "127.0.0.1";
    private static final String VERSION = "g1-b28-3f2a9c1e";

    private HttpServer localWorker;
    private HttpServer gridWorker;
    private HttpInstances instances;

    @BeforeEach
    void startTwoWorkers() throws IOException {
        localWorker = server();
        localWorker.createContext("/index/status", exchange -> answer(exchange, 200,
                "{\"design\": \"local\", \"generation\": 1, \"index_version\": \"" + VERSION + "\"}"));
        localWorker.createContext("/ready/query", exchange -> answer(exchange, 200, "{\"ready\": true}"));
        localWorker.createContext("/internal/placement", exchange -> answer(exchange, 200, "{\"index_version\": \"" + VERSION + "\", "
                + "\"local\": {\"batches\": 28, \"entries\": 2809440, \"postings\": 18204881, \"books\": 2800}, \"grid\": null}"));
        localWorker.createContext("/books/", exchange -> answer(exchange, exchange.getRequestURI().getPath().endsWith("/17") ? 404 : 200, "{}"));
        localWorker.start();
        gridWorker = server();
        gridWorker.createContext("/ready/query", exchange -> answer(exchange, 503, "{\"ready\": false, \"reasons\": [\"loading\"]}"));
        gridWorker.createContext("/internal/placement", exchange -> answer(exchange, 200, "{\"index_version\": null, \"local\": null, "
                + "\"grid\": {\"published_entries_owned\": null, \"published_postings_owned\": null, \"published_metadata_owned\": null}}"));
        gridWorker.start();
        instances = new HttpInstances(new WorkerRequests(HttpClient.newHttpClient(), Duration.ofSeconds(5)));
    }

    @AfterEach
    void stopTheWorkers() {
        localWorker.stop(0);
        gridWorker.stop(0);
    }

    @Test
    void readsTheDesignAndVersionFromTheFirstWorkerThatAnswers() {
        assertEquals(new IndexStatus(IndexDesign.LOCAL, VERSION), instances.indexStatus(List.of(address("n2-w1", gridWorker), address("n1-w1", localWorker))));
    }

    @Test
    void readsAReadyLocalInstanceWithItsCounts() {
        assertEquals(new InstanceIndex("n1-w1", true, Optional.of(VERSION), Optional.of(new PublishedTotals(2_809_440, 18_204_881, 2_800))),
                instances.instance(address("n1-w1", localWorker), IndexDesign.LOCAL));
    }

    @Test
    void aMemberThatHasNotLoadedItsFirstStateReportsNoVersionAndNoCounts() {
        assertEquals(new InstanceIndex("n2-w1", false, Optional.empty(), Optional.empty()),
                instances.instance(address("n2-w1", gridWorker), IndexDesign.GRID));
    }

    @Test
    void aMemberWithoutClusterSafeOrIndexVersionIsNotSettled() {
        assertFalse(instances.settled(address("n2-w1", gridWorker), VERSION));
    }

    @Test
    void listsThePublishedBooksAnInstanceDoesNotServe() {
        assertEquals(List.of(new BookNotServed("n1-w1", 17)), instances.booksNotServed(address("n1-w1", localWorker), List.of(5, 17, 1342)));
    }

    private static HttpServer server() throws IOException {
        return HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
    }

    private static WorkerAddress address(String workerId, HttpServer server) {
        return new WorkerAddress(workerId, workerId.substring(0, 2), LOOPBACK, server.getAddress().getPort());
    }

    private static void answer(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
