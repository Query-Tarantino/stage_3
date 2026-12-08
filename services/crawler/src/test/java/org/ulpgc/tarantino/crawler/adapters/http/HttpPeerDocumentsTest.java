package org.ulpgc.tarantino.crawler.adapters.http;

import com.sun.net.httpserver.HttpServer;
import io.javalin.Javalin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.config.TarantinoService;
import org.ulpgc.tarantino.common.http.TarantinoServer;
import org.ulpgc.tarantino.common.model.WorkerAddress;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.operations.ReplicaLog;
import org.ulpgc.tarantino.crawler.adapters.datalake.batch.BatchBasedDatalakeAdapter;
import org.ulpgc.tarantino.crawler.commands.ReplicateDocumentCommand;
import org.ulpgc.tarantino.crawler.model.book.BookText;
import org.ulpgc.tarantino.crawler.model.book.NodeCopy;
import org.ulpgc.tarantino.crawler.ports.DatalakeStorage;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpPeerDocumentsTest {

    private static final BookText DOCUMENT = new BookText(1342, "Título: Niño", "café");
    private static final Duration TIMEOUT = Duration.ofMillis(500);
    private static final Duration SLOWER_THAN_TIMEOUT = Duration.ofSeconds(3);
    private static final int UNAVAILABLE = 503;

    @TempDir
    Path root;

    private final HttpPeerDocuments peers = new HttpPeerDocuments(TIMEOUT);

    @Test
    void returnsTheCopyTheTargetAcknowledgedAndStored() throws IOException {
        DatalakeStorage targetDatalake = new BatchBasedDatalakeAdapter(root);
        Javalin target = TarantinoServer.start(TarantinoConfig.from(Map.of("TARANTINO_PORT", String.valueOf(freePort())), TarantinoService.WORKER),
                List.of(), new DocumentRoutes(targetDatalake, "n3", List::of, new ReplicateDocumentCommand("n3", 1, List::of, peers,
                        new ReplicaLog(new WorkerIdentity("n3-w1", "n3"))))::register);
        try {
            Optional<NodeCopy> copy = peers.send(worker(target.port()), DOCUMENT);

            assertEquals(Optional.of(new NodeCopy(1342, "n3", DOCUMENT.sha256(), DOCUMENT.bytes())), copy);
            assertEquals(Optional.of(DOCUMENT), targetDatalake.read(1342));
        } finally {
            target.stop();
        }
    }

    @Test
    void leavesUnacknowledgedACopyTheTargetAnswersWithAnotherStatus() throws IOException {
        HttpServer target = answering(Duration.ZERO);
        try {
            assertEquals(Optional.empty(), peers.send(worker(target.getAddress().getPort()), DOCUMENT));
        } finally {
            target.stop(0);
        }
    }

    @Test
    void stopsWaitingForATargetThatDoesNotAnswerWithinThePeerTimeout() throws IOException {
        HttpServer target = answering(SLOWER_THAN_TIMEOUT);
        try {
            long started = System.nanoTime();

            Optional<NodeCopy> copy = peers.send(worker(target.getAddress().getPort()), DOCUMENT);

            assertEquals(Optional.empty(), copy);
            assertTrue(Duration.ofNanos(System.nanoTime() - started).compareTo(SLOWER_THAN_TIMEOUT) < 0);
        } finally {
            target.stop(0);
        }
    }

    @Test
    void leavesUnacknowledgedACopyForATargetThatRefusesTheConnection() throws IOException {
        assertEquals(Optional.empty(), peers.send(worker(freePort()), DOCUMENT));
    }

    private static WorkerAddress worker(int port) {
        return new WorkerAddress("n3-w1", "n3", "localhost", port);
    }

    private static HttpServer answering(Duration delay) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            try {
                Thread.sleep(delay);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(UNAVAILABLE, -1);
            exchange.close();
        });
        server.start();
        return server;
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }
}
