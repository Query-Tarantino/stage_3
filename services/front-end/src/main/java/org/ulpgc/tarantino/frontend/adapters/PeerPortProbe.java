package org.ulpgc.tarantino.frontend.adapters;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.function.BooleanSupplier;

/** Checks availability from the CLI, or starts and checks the peer listener from the desktop service (SPEC §14.4). */
public final class PeerPortProbe implements BooleanSupplier {

    private static final int OK = 200;
    private static final Duration TIMEOUT = Duration.ofSeconds(2);

    private final int port;
    private BooleanSupplier start;
    private boolean started;

    public synchronized void listen(java.util.function.BooleanSupplier start) {
        this.start = start;
        started = start.getAsBoolean();
    }

    public PeerPortProbe(int port) {
        this.port = port;
    }

    @Override
    public synchronized boolean getAsBoolean() {
        if (start == null) return free() || ownServiceAnswers();
        if (!started && free()) started = start.getAsBoolean();
        return started && ownServiceAnswers();
    }

    private boolean free() {
        try (ServerSocket socket = new ServerSocket()) {
            socket.bind(new InetSocketAddress(port));
            return true;
        } catch (IOException taken) {
            return false;
        }
    }

    private boolean ownServiceAnswers() {
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(TIMEOUT).build()) {
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/peer/health")).timeout(TIMEOUT).GET().build();
            return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() == OK;
        } catch (IOException notOurs) {
            return false;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
