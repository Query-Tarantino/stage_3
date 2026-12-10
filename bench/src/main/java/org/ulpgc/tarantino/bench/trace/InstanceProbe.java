package org.ulpgc.tarantino.bench.trace;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.IntPredicate;

/**
 * Asks one instance a route every 200 ms, the period of {@code bench health} (SPEC §9), until its answer meets a
 * condition, and gives the instant, on the operator machine's clock, of the first answer that did (SPEC §12.4). A
 * request that gets no answer counts as status 0.
 */
final class InstanceProbe {

    static final String HEALTH = "/health";
    static final String READY = "/ready/query";
    static final int NO_ANSWER = 0;

    private static final int HTTP_OK = 200;
    private static final Duration PERIOD = Duration.ofMillis(200);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(2);

    private final HttpClient client;
    private final Clock clock;

    InstanceProbe(HttpClient client, Clock clock) {
        this.client = client;
        this.clock = clock;
    }

    static IntPredicate answersOk() {
        return status -> status == HTTP_OK;
    }

    static IntPredicate stopsAnsweringOk() {
        return status -> status != HTTP_OK;
    }

    /** The instant of the first answer of {@code http://<endpoint><route>} that meets {@code condition}, if any comes in time. */
    Optional<Instant> await(String endpoint, String route, IntPredicate condition, Duration timeout) throws InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://" + endpoint + route)).timeout(REQUEST_TIMEOUT).GET().build();
        Instant deadline = clock.instant().plus(timeout);
        while (!clock.instant().isAfter(deadline)) {
            int status = status(request);
            if (condition.test(status)) {
                return Optional.of(clock.instant());
            }
            Thread.sleep(PERIOD);
        }
        return Optional.empty();
    }

    private int status(HttpRequest request) throws InterruptedException {
        try {
            return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (IOException noAnswer) {
            return NO_ANSWER;
        }
    }
}
