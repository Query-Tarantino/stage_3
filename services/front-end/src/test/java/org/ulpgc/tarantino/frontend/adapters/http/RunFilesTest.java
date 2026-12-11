package org.ulpgc.tarantino.frontend.adapters.http;

import io.javalin.Javalin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RunFilesTest {

    @TempDir
    Path root;

    private final HttpClient http = HttpClient.newHttpClient();
    private Javalin server;

    @AfterEach
    void stop() {
        server.stop();
    }

    @Test
    void servesTheFilesOfARunAndNothingOutsideIt() throws Exception {
        Path run = Files.createDirectories(root.resolve("benchmarks/runs/r1/raw"));
        Files.writeString(run.resolve("samples.csv"), "t,v\n");
        Files.writeString(root.resolve("secret.txt"), "no");
        server = Javalin.create();
        new RunFiles(root).register(server, "/peer");
        server.start("127.0.0.1", 0);

        assertEquals("[{\"path\":\"raw/samples.csv\",\"size\":4}]", get("/peer/runs/r1/files").body());
        assertEquals("t,v\n", get("/peer/runs/r1/files/raw/samples.csv").body());
        assertEquals(404, get("/peer/runs/r1/files/..%2F..%2F..%2Fsecret.txt").statusCode());
        assertEquals(404, get("/peer/runs/missing/files").statusCode());
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path)).build(), HttpResponse.BodyHandlers.ofString());
    }
}
