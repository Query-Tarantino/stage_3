package org.ulpgc.tarantino.crawler.adapters.http;

import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.common.model.WorkerAddress;
import org.ulpgc.tarantino.crawler.model.book.BookText;
import org.ulpgc.tarantino.crawler.model.book.NodeCopy;
import org.ulpgc.tarantino.crawler.ports.PeerDocuments;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Sends a copy with {@code PUT /internal/documents/{book_id}} (SPEC §4.6 and §6.8), waiting at most
 * {@code TARANTINO_PEER_TIMEOUT_SECONDS} for the whole answer: only a {@code 201} acknowledges it, and any other answer,
 * a refused connection or a timeout leaves it unacknowledged.
 */
public class HttpPeerDocuments implements PeerDocuments {

    private static final String DOCUMENTS_PATH = "/internal/documents/";
    private static final String CONTENT_TYPE = "Content-Type";
    private static final String JSON = "application/json";
    private static final int CREATED = 201;

    private final HttpClient client;
    private final Duration timeout;

    public HttpPeerDocuments(Duration timeout) {
        this.client = HttpClient.newBuilder().connectTimeout(timeout).build();
        this.timeout = timeout;
    }

    @Override
    public Optional<NodeCopy> send(WorkerAddress target, BookText document) {
        CompletableFuture<HttpResponse<String>> response;
        try {
            response = client.sendAsync(request(target, document), HttpResponse.BodyHandlers.ofString());
        } catch (RuntimeException e) {
            return Optional.empty();
        }
        return await(response);
    }

    private HttpRequest request(WorkerAddress target, BookText document) {
        return HttpRequest.newBuilder(URI.create("http://" + target.host() + ":" + target.port() + DOCUMENTS_PATH + document.bookId()))
                .timeout(timeout)
                .header(CONTENT_TYPE, JSON)
                .PUT(HttpRequest.BodyPublishers.ofString(TarantinoJson.write(CopyBody.of(document))))
                .build();
    }

    private Optional<NodeCopy> await(CompletableFuture<HttpResponse<String>> response) {
        try {
            HttpResponse<String> answer = response.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            return answer.statusCode() == CREATED ? Optional.of(TarantinoJson.read(answer.body(), NodeCopy.class)) : Optional.empty();
        } catch (ExecutionException | TimeoutException | RuntimeException e) {
            response.cancel(true);
            return Optional.empty();
        } catch (InterruptedException e) {
            response.cancel(true);
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }
}
