package org.ulpgc.tarantino.crawler.adapters.http;

import com.fasterxml.jackson.databind.JsonNode;
import io.javalin.Javalin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.config.TarantinoService;
import org.ulpgc.tarantino.common.http.TarantinoServer;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.crawler.adapters.datalake.batch.BatchBasedDatalakeAdapter;
import org.ulpgc.tarantino.crawler.model.book.BookText;
import org.ulpgc.tarantino.crawler.ports.DatalakeStorage;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DocumentRoutesTest {

    private static final BookText PRIDE = new BookText(1342, "Title: Pride and Prejudice", "body");
    private static final String PRIDE_SHA256 = "3883cd162f1449db7e8fe731d35f3a52d0913fab023b94030885fb651cef3fe0";
    private static final int PRIDE_BYTES = 30;

    @TempDir
    Path root;

    private final HttpClient client = HttpClient.newHttpClient();
    private DatalakeStorage datalake;
    private Javalin app;

    @BeforeEach
    void start() throws IOException {
        datalake = new BatchBasedDatalakeAdapter(root);
        TarantinoConfig config = TarantinoConfig.from(Map.of("TARANTINO_PORT", String.valueOf(freePort())), TarantinoService.WORKER);
        app = TarantinoServer.start(config, List.of(), new DocumentRoutes(datalake, "n3")::register);
    }

    @AfterEach
    void stop() {
        app.stop();
        client.close();
    }

    @Test
    void storesACopyWhoseDigestMatchesAndAnswersWhatTheNodeNowHolds() throws IOException, InterruptedException {
        HttpResponse<String> response = put(1342, copy(PRIDE.header(), PRIDE.body(), PRIDE_SHA256));

        assertEquals(201, response.statusCode());
        assertEquals(json(Map.of("book_id", 1342, "node", "n3", "sha256", PRIDE_SHA256, "bytes", PRIDE_BYTES)), json(response.body()));
        assertEquals(Optional.of(PRIDE), datalake.read(1342));
    }

    @Test
    void answersCreatedAgainWhenTheNodeAlreadyHasTheSameCopy() throws IOException, InterruptedException {
        datalake.save(PRIDE);

        HttpResponse<String> response = put(1342, copy(PRIDE.header(), PRIDE.body(), PRIDE_SHA256));

        assertEquals(201, response.statusCode());
        assertEquals(Optional.of(PRIDE), datalake.read(1342));
    }

    @Test
    void rejectsACopyWhoseDigestIsNotTheOneOfItsContentAndWritesNothing() throws IOException, InterruptedException {
        HttpResponse<String> response = put(1342, copy(PRIDE.header(), "another body", PRIDE_SHA256));

        assertInvalid("sha256", response);
        assertTrue(datalake.read(1342).isEmpty());
    }

    @Test
    void rejectsACopyWithoutItsBodyAndWritesNothing() throws IOException, InterruptedException {
        HttpResponse<String> response = put(1342, TarantinoJson.mapper().writeValueAsString(Map.of("header", PRIDE.header(), "sha256", PRIDE_SHA256)));

        assertInvalid("body", response);
        assertTrue(datalake.read(1342).isEmpty());
    }

    @Test
    void servesThisNodesCopyWithTheDigestOfItsFiles() throws IOException, InterruptedException {
        datalake.save(PRIDE);

        HttpResponse<String> response = get("/internal/documents/1342");

        assertEquals(200, response.statusCode());
        assertEquals(json(Map.of("book_id", 1342, "header", PRIDE.header(), "body", PRIDE.body(), "sha256", PRIDE_SHA256)), json(response.body()));
    }

    @Test
    void servesTheDigestOfTheFilesAsTheyAreNotTheOneTheyWereStoredWith() throws IOException, InterruptedException {
        datalake.save(PRIDE);
        Files.writeString(root.resolve("1/1342.body.txt"), "damaged");

        HttpResponse<String> response = get("/internal/documents/1342");

        assertEquals(new BookText(1342, PRIDE.header(), "damaged").sha256(), json(response.body()).get("sha256").asText());
    }

    @Test
    void servesOnlyTheDigestAndSizeOfThisNodesCopy() throws IOException, InterruptedException {
        datalake.save(PRIDE);

        HttpResponse<String> response = get("/internal/documents/1342/digest");

        assertEquals(200, response.statusCode());
        assertEquals(json(Map.of("book_id", 1342, "node", "n3", "sha256", PRIDE_SHA256, "bytes", PRIDE_BYTES)), json(response.body()));
    }

    @Test
    void answersBookNotFoundForADocumentThisNodeDoesNotHold() throws IOException, InterruptedException {
        for (String path : List.of("/internal/documents/1342", "/internal/documents/1342/digest")) {
            HttpResponse<String> response = get(path);

            assertEquals(404, response.statusCode());
            assertEquals("BOOK_NOT_FOUND", json(response.body()).get("code").asText());
        }
    }

    private static void assertInvalid(String parameter, HttpResponse<String> response) throws IOException {
        JsonNode problem = json(response.body());
        assertEquals(400, response.statusCode());
        assertEquals("INVALID_PARAMETER", problem.get("code").asText());
        assertEquals(parameter, problem.get("parameter").asText());
    }

    private HttpResponse<String> put(int bookId, String body) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + app.port() + "/internal/documents/" + bookId))
                .PUT(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + app.port() + path)).GET().build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static String copy(String header, String body, String sha256) throws IOException {
        return TarantinoJson.mapper().writeValueAsString(Map.of("header", header, "body", body, "sha256", sha256));
    }

    private static JsonNode json(String body) throws IOException {
        return TarantinoJson.mapper().readTree(body);
    }

    private static JsonNode json(Map<String, Object> fields) {
        return TarantinoJson.mapper().valueToTree(fields);
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }
}
