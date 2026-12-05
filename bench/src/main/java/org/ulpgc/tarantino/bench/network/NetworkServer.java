package org.ulpgc.tarantino.bench.network;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * The far end of one measure (SPEC §9): it serves the two connections of one client, the round trips and the bulk
 * transfer, in either order, and returns, so the {@code ssh} that started it ends with it.
 */
public final class NetworkServer {

    private static final int CONNECTIONS_PER_CLIENT = 2;
    private static final int END_OF_STREAM = -1;

    private final NetworkProbe probe;

    public NetworkServer(NetworkProbe probe) {
        this.probe = probe;
    }

    public void serveOneClient(ServerSocket listening) throws IOException {
        listening.setSoTimeout((int) NetworkProbe.SOCKET_TIMEOUT.toMillis());
        for (int connection = 0; connection < CONNECTIONS_PER_CLIENT; connection++) {
            try (Socket socket = listening.accept()) {
                serve(socket);
            }
        }
    }

    private void serve(Socket socket) throws IOException {
        socket.setSoTimeout((int) NetworkProbe.SOCKET_TIMEOUT.toMillis());
        socket.setTcpNoDelay(true);
        InputStream in = socket.getInputStream();
        int kind = in.read();
        switch (kind) {
            case NetworkProbe.ROUND_TRIPS -> echo(in, socket);
            case NetworkProbe.BULK -> countUntilTheEnd(in, socket);
            default -> throw new IOException("Unknown kind of connection: " + kind);
        }
    }

    private void echo(InputStream in, Socket socket) throws IOException {
        byte[] message = new byte[probe.messageBytes()];
        while (in.readNBytes(message, 0, message.length) == message.length) {
            socket.getOutputStream().write(message);
        }
    }

    private static void countUntilTheEnd(InputStream in, Socket socket) throws IOException {
        byte[] chunk = new byte[NetworkProbe.BULK_CHUNK_BYTES];
        long received = 0;
        for (int read = in.read(chunk); read != END_OF_STREAM; read = in.read(chunk)) {
            received += read;
        }
        DataOutputStream out = new DataOutputStream(socket.getOutputStream());
        out.writeLong(received);
        out.flush();
    }
}
