package org.ulpgc.tarantino.bench.network;

import java.time.Duration;

/**
 * What one measure of a link sends (SPEC §9): {@code rounds} round trips of {@code messageBytes} on one TCP connection,
 * then {@code bulk} of transfer on another. Each connection opens with one byte that says which of the two it is.
 */
public record NetworkProbe(int rounds, int messageBytes, Duration bulk) {

    public static final NetworkProbe SPEC = new NetworkProbe(1_000, 64, Duration.ofSeconds(10));

    static final int ROUND_TRIPS = 'R';
    static final int BULK = 'B';
    static final int BULK_CHUNK_BYTES = 64 * 1024;
    static final Duration SOCKET_TIMEOUT = Duration.ofSeconds(30);
    static final Duration SERVER_START = Duration.ofSeconds(30);
    static final Duration RECONNECT_PAUSE = Duration.ofMillis(200);
}
