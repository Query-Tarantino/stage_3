package org.ulpgc.tarantino.devops.builds.adapters;

import org.ulpgc.tarantino.devops.builds.ports.BookSource;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;

/** One HTTP request per book to a Gutenberg mirror, retried as {@code fill_cache.sh} retried it with curl (SPEC §9). */
public final class HttpBookSource implements BookSource {

    public static final String MIRROR = "https://mirror.cs.odu.edu/gutenberg-epub/%d/pg%d.txt";
    private static final int ATTEMPTS = 4;
    private static final Duration BETWEEN_ATTEMPTS = Duration.ofSeconds(2);
    private static final Duration ANSWER = Duration.ofMinutes(2);
    private static final int OK = 200;
    private static final int NOT_FOUND = 404;

    private final String template;
    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(10)).build();

    public HttpBookSource(String template) {
        this.template = template;
    }

    @Override
    public Optional<byte[]> text(int bookId) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(template.formatted(bookId, bookId))).timeout(ANSWER).GET().build();
        IOException last = null;
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            try {
                HttpResponse<byte[]> answer = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
                if (answer.statusCode() == OK || answer.statusCode() == NOT_FOUND) {
                    return answer.statusCode() == OK ? Optional.of(answer.body()) : Optional.empty();
                }
                last = new IOException("Book " + bookId + " failed with HTTP " + answer.statusCode());
            } catch (IOException failed) {
                last = failed;
            }
            Thread.sleep(BETWEEN_ATTEMPTS);
        }
        throw last;
    }
}
