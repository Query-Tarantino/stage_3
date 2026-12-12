package org.ulpgc.tarantino.bench.network;

import java.io.IOException;

/** One computer of a session as an end of a link measure (SPEC §9): it serves one client, or measures one link. */
public interface Computer {

    String name();

    String address();

    /** Starts a server for one client on {@code port}, or on any free port if it is 0. */
    ServerRun serve(int port) throws IOException;

    LinkMeasure measure(String host, int port) throws IOException;

    /** A server started for one client: the port it listens on; it ends on its own after its client, or when closed. */
    interface ServerRun extends AutoCloseable {

        int port();

        /** Waits for the server to end after its client, and ends it if it has not ended in time. */
        void awaitEnd();

        /** Ends the server now, if it is still running. */
        @Override
        void close();
    }
}
