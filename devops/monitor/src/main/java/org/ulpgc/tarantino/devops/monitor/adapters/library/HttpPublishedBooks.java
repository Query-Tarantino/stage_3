package org.ulpgc.tarantino.devops.monitor.adapters.library;

import com.fasterxml.jackson.databind.JsonNode;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.devops.monitor.model.library.BookFacts;
import org.ulpgc.tarantino.devops.monitor.ports.PublishedBooks;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/** {@code GET /books/{book_id}} on the public port of the group's gateways, the first that answers (SPEC §6.1). */
public final class HttpPublishedBooks implements PublishedBooks {

    private static final Duration TIMEOUT = Duration.ofSeconds(3);
    private static final int OK = 200;

    private final Supplier<List<String>> gateways;
    private final int publicPort;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();

    public HttpPublishedBooks(Supplier<List<String>> gateways, int publicPort) {
        this.gateways = gateways;
        this.publicPort = publicPort;
    }

    @Override
    public Optional<BookFacts> facts(int bookId) {
        return gateways.get().stream().map(gateway -> ask(gateway, bookId)).flatMap(Optional::stream).findFirst();
    }

    private Optional<BookFacts> ask(String gateway, int bookId) {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://" + gateway + ":" + publicPort + "/books/" + bookId)).timeout(TIMEOUT).GET().build();
        try {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != OK) {
                return Optional.empty();
            }
            JsonNode book = TarantinoJson.read(response.body(), JsonNode.class);
            return Optional.of(new BookFacts(text(book, "title"), text(book, "author"), text(book, "language")));
        } catch (IOException unanswered) {
            return Optional.empty();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private static String text(JsonNode book, String field) {
        return book.path(field).isTextual() ? book.path(field).asText() : null;
    }
}
