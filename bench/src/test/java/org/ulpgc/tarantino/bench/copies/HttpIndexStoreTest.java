package org.ulpgc.tarantino.bench.copies;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.OptionalDouble;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HttpIndexStoreTest {

    @Test
    void givesTheLocalIndexSizeAndNothingInGrid() throws IOException {
        assertEquals(OptionalDouble.of(512.5), answering(200, "{\"design\":\"local\",\"index_size_mb\":512.5}", HttpIndexStore::mebibytes));
        assertEquals(OptionalDouble.empty(), answering(200, "{\"design\":\"grid\",\"index_size_mb\":300.0}", HttpIndexStore::mebibytes));
    }

    @Test
    void refusesAnAnswerThatIsNotAStatus() {
        assertThrows(IllegalStateException.class,
                () -> answering(503, "{\"status\":503,\"code\":\"DEPENDENCY_UNAVAILABLE\"}", HttpIndexStore::mebibytes));
        assertThrows(IllegalStateException.class, () -> answering(200, "{\"index_size_mb\":1.0}", HttpIndexStore::mebibytes));
    }

    private static OptionalDouble answering(int status, String body, Function<HttpIndexStore, OptionalDouble> ask)
            throws IOException {
        HttpServer gateway = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        gateway.createContext("/index/status", exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        gateway.start();
        try {
            return ask.apply(new HttpIndexStore("http://127.0.0.1:" + gateway.getAddress().getPort()));
        } finally {
            gateway.stop(0);
        }
    }
}
