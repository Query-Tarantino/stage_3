package org.ulpgc.tarantino.bench.network;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** The computer {@code bench} runs on, the operator machine: it serves and measures inside this process. */
record LocalComputer(String name, String address, NetworkProbe probe) implements Computer {

    @Override
    public ServerRun serve(int port) throws IOException {
        ServerSocket listening = new ServerSocket(port);
        CompletableFuture<Void> serving = CompletableFuture.runAsync(() -> {
            try (listening) {
                new NetworkServer(probe).serveOneClient(listening);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        return new ServerRun() {
            @Override
            public int port() {
                return listening.getLocalPort();
            }

            @Override
            public void awaitEnd() {
                awaitOrEnd(serving, listening);
            }

            @Override
            public void close() {
                closeQuietly(listening);
            }
        };
    }

    @Override
    public LinkMeasure measure(String host, int port) throws IOException {
        return new NetworkClient(probe).measure(host, port);
    }

    private static void awaitOrEnd(CompletableFuture<Void> serving, ServerSocket listening) {
        try {
            serving.get(NetworkProbe.SOCKET_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            closeQuietly(listening);
        }
    }

    private static void closeQuietly(ServerSocket listening) {
        try {
            listening.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
