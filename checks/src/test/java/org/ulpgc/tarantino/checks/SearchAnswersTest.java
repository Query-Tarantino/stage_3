package org.ulpgc.tarantino.checks;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SearchAnswersTest {

    private static final String FIRST_PAGE_WITHOUT_IT = result(84, "Frankenstein", "Mary Shelley");
    private static final String WIDEST_PAGE_WITH_IT = FIRST_PAGE_WITHOUT_IT + "," + result(1342, "Pride and Prejudice", "Jane Austen");

    private final List<String> queries = new CopyOnWriteArrayList<>();
    private HttpServer frontEnd;

    @BeforeEach
    void start() throws IOException {
        frontEnd = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        frontEnd.createContext("/search", this::search);
        frontEnd.start();
    }

    @AfterEach
    void stop() {
        frontEnd.stop(0);
    }

    @Test
    void findsABookThatRanksBelowTheDefaultPageOfTheWholeCorpus() throws Exception {
        CheckedClient client = new CheckedClient(OpenApiValidator.load(RepositoryFiles.require("api/openapi.yaml")));
        SearchAnswers answers = new SearchAnswers(client, "http://127.0.0.1:" + frontEnd.getAddress().getPort());

        JsonNode answer = answers.findsPrideAndPrejudice("/search?q=pride%20prejudice");

        assertEquals(2, answer.get("total").asInt());
        assertEquals(List.of("q=pride%20prejudice&limit=100"), queries);
    }

    private void search(HttpExchange exchange) throws IOException {
        String query = exchange.getRequestURI().getRawQuery();
        queries.add(query);
        boolean widest = query.contains("limit=100");
        String body = "{\"query\":\"pride prejudice\",\"filters\":{},\"total\":2,\"offset\":0,\"limit\":" + (widest ? 100 : 20)
                + ",\"results\":[" + (widest ? WIDEST_PAGE_WITH_IT : FIRST_PAGE_WITHOUT_IT) + "]}";
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.getResponseHeaders().add("X-Request-Id", "r-" + queries.size());
        exchange.getResponseHeaders().add("X-Tarantino-Worker", "n1-w1");
        exchange.getResponseHeaders().add("X-Tarantino-Node", "n1");
        exchange.getResponseHeaders().add("X-Tarantino-Index-Version", "g1-b1-0a1b2c3d");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static String result(int bookId, String title, String author) {
        return "{\"book_id\":" + bookId + ",\"title\":\"" + title + "\",\"author\":\"" + author + "\",\"language\":\"en\",\"year\":1998}";
    }
}
