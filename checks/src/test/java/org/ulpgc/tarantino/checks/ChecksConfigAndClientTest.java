package org.ulpgc.tarantino.checks;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.net.InetSocketAddress;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChecksConfigAndClientTest {

    @Test
    void usesStage3DefaultsWhenVariablesAreUnset() {
        ChecksConfig config = ChecksConfig.from(Map.of());
        assertEquals("http://localhost:8080", config.publicUrl());
        assertEquals("http://localhost:8081", config.operationalUrl());
        assertEquals(Duration.ofSeconds(5), config.connectTimeout());
        assertEquals(Duration.ofSeconds(20), config.requestTimeout());
        assertTrue(config.sshUser().isEmpty());
    }

    @Test
    void readsPublicUrlAndIgnoresLegacyFrontendUrl() {
        ChecksConfig fromPublic = ChecksConfig.from(Map.of(
                "TARANTINO_PUBLIC_URL", "http://10.0.0.11:80/",
                "TARANTINO_OPERATIONAL_URL", "http://10.0.0.11:8081/",
                "TARANTINO_REQUEST_TIMEOUT_SECONDS", "35",
                "TARANTINO_SSH_USER", "labuser"
        ));
        assertEquals("http://10.0.0.11:80", fromPublic.publicUrl());
        assertEquals("http://10.0.0.11:8081", fromPublic.operationalUrl());
        assertEquals(Duration.ofSeconds(35), fromPublic.requestTimeout());
        assertEquals("labuser", fromPublic.sshUser().orElseThrow());

        ChecksConfig legacyOnly = ChecksConfig.from(Map.of(
                "TARANTINO_FRONTEND_URL", "http://10.0.0.99:8080"
        ));
        assertEquals("http://localhost:8080", legacyOnly.publicUrl());
    }

    @Test
    void rejectsInvalidPublicUrlValues() {
        List<String> invalidUrls = List.of("", "   ", "ftp://localhost:8080", "localhost:8080", "http:///missing-host", "http://localhost:80?x=1");
        for (String invalid : invalidUrls) {
            IllegalArgumentException error = assertThrows(
                    IllegalArgumentException.class,
                    () -> ChecksConfig.from(Map.of("TARANTINO_PUBLIC_URL", invalid)));
            assertTrue(error.getMessage().contains("TARANTINO_PUBLIC_URL"), error.getMessage());
        }
    }

    @Test
    void rejectsInvalidRequestTimeoutValues() {
        List<String> invalidTimeouts = List.of("", "   ", "0", "-1", "-20", "abc", "12.5");
        for (String invalid : invalidTimeouts) {
            IllegalArgumentException error = assertThrows(
                    IllegalArgumentException.class,
                    () -> ChecksConfig.from(Map.of("TARANTINO_REQUEST_TIMEOUT_SECONDS", invalid)));
            assertTrue(error.getMessage().contains("TARANTINO_REQUEST_TIMEOUT_SECONDS"), error.getMessage());
        }
    }

    @Test
    void enforcesSeparateConnectAndRequestTimeoutsInCheckedClient() throws Exception {
        OpenApiValidator validator = OpenApiValidator.load(RepositoryFiles.require("api/openapi.yaml"));
        CheckedClient defaultClient = new CheckedClient(validator);
        assertEquals(Duration.ofSeconds(5), defaultClient.connectTimeout());
        assertEquals(Duration.ofSeconds(20), defaultClient.requestTimeout());

        assertThrows(IllegalArgumentException.class,
                () -> new CheckedClient(validator, Duration.ZERO, Duration.ofSeconds(5)));
        assertThrows(IllegalArgumentException.class,
                () -> new CheckedClient(validator, Duration.ofSeconds(2), Duration.ofSeconds(-1)));

        HttpServer slowServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        slowServer.createContext("/slow", exchange -> {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            byte[] body = "{}".getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        slowServer.start();
        try {
            CheckedClient fastTimeoutClient = new CheckedClient(validator, Duration.ofSeconds(3), Duration.ofMillis(150));
            String url = "http://127.0.0.1:" + slowServer.getAddress().getPort() + "/slow";
            assertThrows(HttpTimeoutException.class, () -> fastTimeoutClient.getRaw(url));
        } finally {
            slowServer.stop(0);
        }
    }

    @Test
    void validatorSupportsOptionalAndRequiredResponseHeaders() throws Exception {
        String inlineSpec = """
                {
                  "openapi": "3.1.0",
                  "paths": {
                    "/search": {
                      "get": {
                        "responses": {
                          "200": {
                            "headers": {
                              "X-Request-Id": {
                                "required": true,
                                "schema": { "type": "string", "pattern": "^.*\\\\S.*$" }
                              },
                              "X-Tarantino-Computed-By": {
                                "required": false,
                                "schema": { "type": "string", "pattern": "^[^,\\\\s]+(,[^,\\\\s]+)*$" }
                              }
                            },
                            "content": {
                              "application/json": {
                                "schema": { "type": "object" }
                              }
                            }
                          }
                        }
                      }
                    }
                  }
                }
                """;
        JsonNode root = TarantinoJson.mapper().readTree(inlineSpec);
        OpenApiValidator validator = new OpenApiValidator(root);

        Map<String, List<String>> untraced = Map.of(
                "Content-Type", List.of("application/json"),
                "X-Request-Id", List.of("req-1")
        );
        assertDoesNotThrow(() -> validator.validateResponse("GET", "/search", 200, untraced, "{}"));

        Map<String, List<String>> traced = Map.of(
                "Content-Type", List.of("application/json"),
                "X-Request-Id", List.of("req-1"),
                "X-Tarantino-Computed-By", List.of("n1-w1,n2-w1")
        );
        assertDoesNotThrow(() -> validator.validateResponse("GET", "/search", 200, traced, "{}"));

        Map<String, List<String>> malformedOptional = Map.of(
                "Content-Type", List.of("application/json"),
                "X-Request-Id", List.of("req-1"),
                "X-Tarantino-Computed-By", List.of("bad value with spaces")
        );
        assertThrows(AssertionError.class, () -> validator.validateResponse("GET", "/search", 200, malformedOptional, "{}"));

        Map<String, List<String>> missingRequired = Map.of(
                "Content-Type", List.of("application/json")
        );
        assertThrows(AssertionError.class, () -> validator.validateResponse("GET", "/search", 200, missingRequired, "{}"));
    }
}
