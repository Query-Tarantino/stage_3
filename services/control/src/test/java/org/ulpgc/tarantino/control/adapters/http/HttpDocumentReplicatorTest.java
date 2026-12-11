package org.ulpgc.tarantino.control.adapters.http;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.model.WorkerAddress;
import org.ulpgc.tarantino.control.model.ReplicationOutcome;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HttpDocumentReplicatorTest {

    private static final String LOOPBACK = "127.0.0.1";
    private static final Map<Integer, Integer> STATUS_BY_BOOK = Map.of(1, 200, 2, 400, 3, 404, 4, 503);

    private final List<String> requests = new CopyOnWriteArrayList<>();
    private HttpServer worker;

    @BeforeEach
    void startAWorkerThatAnswersEachBookWithItsStatus() throws IOException {
        worker = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
        worker.createContext("/internal/documents/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requests.add(exchange.getRequestMethod() + " " + path + " " + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            int bookId = Integer.parseInt(path.split("/")[3]);
            int status = STATUS_BY_BOOK.get(bookId);
            byte[] body = "{\"sha256\":\"expected\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, status == 200 ? body.length : -1);
            if (status == 200) exchange.getResponseBody().write(body);
            exchange.close();
        });
        worker.start();
    }

    @AfterEach
    void stopTheWorker() {
        worker.stop(0);
    }

    @Test
    void asksTheHolderToCopyTheBookToTheTargetNode() {
        assertEquals(ReplicationOutcome.COPIED, replicator().replicate(holder(), 1, "n4", "expected"));
        assertEquals(List.of("POST /internal/documents/1/replicate {\"target\":\"n4\"}"), requests);
    }

    @Test
    void rejectsACopyWithTheWrongDigest() {
        assertEquals(ReplicationOutcome.UNAVAILABLE, replicator().replicate(holder(), 1, "n4", "different"));
    }

    @Test
    void tellsATargetWithoutWorkerFromABookNotHeldAndFromAnyOtherAnswer() {
        assertEquals(ReplicationOutcome.TARGET_WITHOUT_WORKER, replicator().replicate(holder(), 2, "n4", "expected"));
        assertEquals(ReplicationOutcome.NOT_HELD, replicator().replicate(holder(), 3, "n4", "expected"));
        assertEquals(ReplicationOutcome.UNAVAILABLE, replicator().replicate(holder(), 4, "n4", "expected"));
    }

    @Test
    void aWorkerThatDoesNotAnswerLeavesTheBookForTheNextPass() {
        WorkerAddress gone = holder();
        worker.stop(0);

        assertEquals(ReplicationOutcome.NO_ANSWER, replicator().replicate(gone, 1, "n4", "expected"));
    }

    private HttpDocumentReplicator replicator() {
        return new HttpDocumentReplicator(HttpClient.newHttpClient(), Duration.ofSeconds(5));
    }

    private WorkerAddress holder() {
        return new WorkerAddress("n1-w1", "n1", LOOPBACK, worker.getAddress().getPort());
    }
}
