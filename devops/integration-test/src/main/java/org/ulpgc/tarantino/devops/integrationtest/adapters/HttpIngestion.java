package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.ulpgc.tarantino.devops.integrationtest.ports.BackgroundTools;
import org.ulpgc.tarantino.devops.integrationtest.ports.Ingestion;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

/**
 * Sends the books on a virtual thread as {@code ingest_until_accepted} did: each one again every
 * {@code retry} until a {@code 2xx}, each request given up after {@value #REQUEST_TIMEOUT_SECONDS} s.
 */
public final class HttpIngestion implements Ingestion {

    private static final int REQUEST_TIMEOUT_SECONDS = 10;
    private static final int SUCCESS_CLASS = 2;
    private static final int STATUS_CLASS = 100;

    private final HttpClient client = HttpClient.newHttpClient();
    private final Duration retry;

    public HttpIngestion(Duration retry) {
        this.retry = retry;
    }

    @Override
    public BackgroundTools.Running submit(String operationalUrl, List<String> bookIds) {
        Thread sender = Thread.ofVirtual().name("ingest-tranche").start(() -> sendAll(operationalUrl, bookIds));
        return () -> {
            sender.interrupt();
            sender.join();
            return 0;
        };
    }

    private void sendAll(String operationalUrl, List<String> bookIds) {
        try {
            for (String bookId : bookIds) {
                while (!accepted(operationalUrl, bookId)) {
                    Thread.sleep(retry);
                }
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean accepted(String operationalUrl, String bookId) throws InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(operationalUrl + "/ingest/" + bookId))
                .timeout(Duration.ofSeconds(REQUEST_TIMEOUT_SECONDS)).POST(HttpRequest.BodyPublishers.noBody()).build();
        try {
            return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() / STATUS_CLASS == SUCCESS_CLASS;
        } catch (IOException unreachable) {
            return false;
        }
    }
}
