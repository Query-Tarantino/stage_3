package org.ulpgc.tarantino.devops.integrationtest.adapters;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpIngestionTest {

    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final AtomicInteger refusals = new AtomicInteger(2);
    private final CountDownLatch lastAccepted = new CountDownLatch(1);
    private HttpServer control;

    @BeforeEach
    void control() throws IOException {
        control = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        control.createContext("/ingest/", exchange -> {
            String bookId = exchange.getRequestURI().getPath().substring("/ingest/".length());
            requests.add(exchange.getRequestMethod() + " " + bookId);
            boolean accepted = !bookId.equals("84") || refusals.getAndDecrement() <= 0;
            exchange.sendResponseHeaders(accepted ? 202 : 503, -1);
            exchange.close();
            if (accepted && bookId.equals("11")) {
                lastAccepted.countDown();
            }
        });
        control.start();
    }

    @AfterEach
    void stopControl() {
        control.stop(0);
    }

    @Test
    void sendsEveryBookInOrderAgainUntilItIsAccepted() throws Exception {
        var ingestion = new HttpIngestion(Duration.ofMillis(10)).submit(url(), List.of("1342", "84", "11"));

        assertTrue(lastAccepted.await(5, TimeUnit.SECONDS));
        assertEquals(0, ingestion.stop());
        assertEquals(List.of("POST 1342", "POST 84", "POST 84", "POST 84", "POST 11"), requests);
    }

    @Test
    void stopsRetryingWhenStopped() throws Exception {
        refusals.set(Integer.MAX_VALUE);
        var ingestion = new HttpIngestion(Duration.ofMillis(10)).submit(url(), List.of("84", "11"));

        assertEquals(0, ingestion.stop());
        int sent = requests.size();
        Thread.sleep(50);
        assertEquals(sent, requests.size());
        assertTrue(requests.stream().noneMatch(request -> request.endsWith(" 11")));
    }

    private String url() {
        return "http://127.0.0.1:" + control.getAddress().getPort();
    }
}
