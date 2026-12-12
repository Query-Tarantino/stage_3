package org.ulpgc.tarantino.bench.health;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.bench.health.ConsulHealthClient.ConsulQueryException;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpConsulHealthClientTest {

    @Test
    void fetchesSinglePassingInstanceWithoutPassingQueryFilter() throws Exception {
        AtomicReference<String> rawPath = new AtomicReference<>();
        AtomicReference<String> rawQuery = new AtomicReference<>();
        String payload = """
                [
                  {
                    "Node": {"Node": "n1", "Address": "10.0.0.11"},
                    "Service": {
                      "ID": "n1-w1-query",
                      "Service": "tarantino-query",
                      "Address": "10.0.0.11",
                      "Port": 7000,
                      "Meta": {"worker_id": "n1-w1", "node": "n1", "design": "grid"}
                    },
                    "Checks": [
                      {"CheckID": "serfHealth", "ServiceID": "", "Status": "passing", "Output": "Agent alive"},
                      {"CheckID": "service:n1-w1-query", "ServiceID": "n1-w1-query", "Status": "passing", "Output": "HTTP 200"}
                    ]
                  }
                ]
                """;
        HttpServer server = startServer(200, payload, rawPath, rawQuery);
        try (HttpConsulHealthClient client = new HttpConsulHealthClient("http://127.0.0.1:" + server.getAddress().getPort())) {
            List<ServiceHealth> results = client.fetch();

            assertEquals("/v1/health/service/tarantino-query", rawPath.get());
            assertNull(rawQuery.get());
            assertEquals(1, results.size());
            ServiceHealth health = results.getFirst();
            assertEquals("n1-w1", health.workerId());
            assertEquals("n1", health.node());
            assertEquals("grid", health.design());
            assertEquals("10.0.0.11", health.address());
            assertEquals(7000, health.port());
            assertEquals("n1-w1-query", health.serviceId());
            assertEquals(HealthStatus.PASSING, health.aggregateStatus());
            assertEquals(HealthStatus.PASSING, health.serviceCheckStatus());
            assertEquals(HealthStatus.PASSING, health.nodeCheckStatus());
            assertEquals(2, health.checks().size());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void ordersMultipleInstancesDeterministicallyByWorkerIdAndServiceId() throws Exception {
        String payload = """
                [
                  {
                    "Node": {"Node": "n3", "Address": "10.0.0.13"},
                    "Service": {"ID": "n3-w1-query", "Address": "10.0.0.13", "Port": 7000, "Meta": {"worker_id": "n3-w1", "node": "n3"}},
                    "Checks": [{"CheckID": "service:n3-w1-query", "ServiceID": "n3-w1-query", "Status": "passing"}]
                  },
                  {
                    "Node": {"Node": "n1", "Address": "10.0.0.11"},
                    "Service": {"ID": "n1-w2-query", "Address": "10.0.0.11", "Port": 7010, "Meta": {"worker_id": "n1-w2", "node": "n1"}},
                    "Checks": [{"CheckID": "service:n1-w2-query", "ServiceID": "n1-w2-query", "Status": "passing"}]
                  },
                  {
                    "Node": {"Node": "n1", "Address": "10.0.0.11"},
                    "Service": {"ID": "n1-w1-query", "Address": "10.0.0.11", "Port": 7000, "Meta": {"worker_id": "n1-w1", "node": "n1"}},
                    "Checks": [{"CheckID": "service:n1-w1-query", "ServiceID": "n1-w1-query", "Status": "passing"}]
                  }
                ]
                """;
        List<ServiceHealth> results = HttpConsulHealthClient.parseResponse(payload);
        assertEquals(List.of("n1-w1", "n1-w2", "n3-w1"), results.stream().map(ServiceHealth::workerId).toList());
        assertEquals(List.of("n1-w1-query", "n1-w2-query", "n3-w1-query"), results.stream().map(ServiceHealth::serviceId).toList());
    }

    @Test
    void distinguishesServiceCriticalNodeCriticalWarningMaintenanceEmptyAndUnknownChecks() throws Exception {
        String payload = """
                [
                  {
                    "Node": {"Node": "n1", "Address": "10.0.0.11"},
                    "Service": {"ID": "n1-w1-query", "Address": "10.0.0.11", "Port": 7000, "Meta": {"worker_id": "n1-w1", "node": "n1"}},
                    "Checks": [
                      {"CheckID": "serfHealth", "ServiceID": "", "Status": "passing"},
                      {"CheckID": "service:n1-w1-query", "ServiceID": "n1-w1-query", "Status": "critical", "Output": "HTTP 503"}
                    ]
                  },
                  {
                    "Node": {"Node": "n2", "Address": "10.0.0.12"},
                    "Service": {"ID": "n2-w1-query", "Address": "10.0.0.12", "Port": 7000, "Meta": {"worker_id": "n2-w1", "node": "n2"}},
                    "Checks": [
                      {"CheckID": "serfHealth", "ServiceID": "", "Status": "critical"},
                      {"CheckID": "service:n2-w1-query", "ServiceID": "n2-w1-query", "Status": "passing"}
                    ]
                  },
                  {
                    "Node": {"Node": "n3", "Address": "10.0.0.13"},
                    "Service": {"ID": "n3-w1-query", "Address": "10.0.0.13", "Port": 7000, "Meta": {"worker_id": "n3-w1", "node": "n3"}},
                    "Checks": [
                      {"CheckID": "serfHealth", "ServiceID": "", "Status": "passing"},
                      {"CheckID": "service:n3-w1-query", "ServiceID": "n3-w1-query", "Status": "warning"}
                    ]
                  },
                  {
                    "Node": {"Node": "n4", "Address": "10.0.0.14"},
                    "Service": {"ID": "n4-w1-query", "Address": "10.0.0.14", "Port": 7000, "Meta": {"worker_id": "n4-w1", "node": "n4"}},
                    "Checks": [
                      {"CheckID": "serfHealth", "ServiceID": "", "Status": "passing"},
                      {"CheckID": "_service_maintenance:n4-w1-query", "ServiceID": "n4-w1-query", "Status": "critical"}
                    ]
                  },
                  {
                    "Node": {"Node": "n5", "Address": "10.0.0.15"},
                    "Service": {"ID": "n5-w1-query", "Address": "10.0.0.15", "Port": 7000, "Meta": {"worker_id": "n5-w1", "node": "n5"}},
                    "Checks": [
                      {"CheckID": "serfHealth", "ServiceID": "", "Status": "passing"},
                      {"CheckID": "service:n5-w1-query", "ServiceID": "n5-w1-query", "Status": "maintenance"}
                    ]
                  },
                  {
                    "Node": {"Node": "n6", "Address": "10.0.0.16"},
                    "Service": {"ID": "n6-w1-query", "Address": "10.0.0.16", "Port": 7000, "Meta": {"worker_id": "n6-w1", "node": "n6"}},
                    "Checks": []
                  },
                  {
                    "Node": {"Node": "n7", "Address": "10.0.0.17"},
                    "Service": {"ID": "n7-w1-query", "Address": "10.0.0.17", "Port": 7000, "Meta": {"worker_id": "n7-w1", "node": "n7"}},
                    "Checks": [
                      {"CheckID": "serfHealth", "ServiceID": "", "Status": "passing"},
                      {"CheckID": "service:n7-w1-query", "ServiceID": "n7-w1-query", "Status": "weird-status"}
                    ]
                  }
                ]
                """;
        List<ServiceHealth> results = HttpConsulHealthClient.parseResponse(payload);
        assertEquals(7, results.size());

        ServiceHealth serviceCritical = results.get(0);
        assertEquals(HealthStatus.CRITICAL, serviceCritical.aggregateStatus());
        assertEquals(HealthStatus.CRITICAL, serviceCritical.serviceCheckStatus());
        assertEquals(HealthStatus.PASSING, serviceCritical.nodeCheckStatus());

        ServiceHealth nodeCritical = results.get(1);
        assertEquals(HealthStatus.CRITICAL, nodeCritical.aggregateStatus());
        assertEquals(HealthStatus.PASSING, nodeCritical.serviceCheckStatus());
        assertEquals(HealthStatus.CRITICAL, nodeCritical.nodeCheckStatus());

        ServiceHealth warning = results.get(2);
        assertEquals(HealthStatus.WARNING, warning.aggregateStatus());
        assertEquals(HealthStatus.WARNING, warning.serviceCheckStatus());

        ServiceHealth maintenanceByCheckId = results.get(3);
        assertEquals(HealthStatus.MAINTENANCE, maintenanceByCheckId.aggregateStatus());
        assertEquals(HealthStatus.MAINTENANCE, maintenanceByCheckId.serviceCheckStatus());

        ServiceHealth maintenanceByStatus = results.get(4);
        assertEquals(HealthStatus.MAINTENANCE, maintenanceByStatus.aggregateStatus());
        assertEquals(HealthStatus.MAINTENANCE, maintenanceByStatus.serviceCheckStatus());

        ServiceHealth emptyChecks = results.get(5);
        assertEquals(HealthStatus.UNKNOWN, emptyChecks.aggregateStatus());
        assertEquals(HealthStatus.UNKNOWN, emptyChecks.serviceCheckStatus());
        assertEquals(HealthStatus.UNKNOWN, emptyChecks.nodeCheckStatus());

        ServiceHealth unknownStatus = results.get(6);
        assertEquals(HealthStatus.UNKNOWN, unknownStatus.aggregateStatus());
        assertEquals(HealthStatus.UNKNOWN, unknownStatus.serviceCheckStatus());
        assertEquals("weird-status", unknownStatus.checks().get(1).rawStatus());
    }

    @Test
    void appliesDocumentedFallbacksForPartialMetadataAndMissingOptionalFields() throws Exception {
        String payload = """
                [
                  {
                    "Node": {"Node": "n2", "Address": "10.0.0.12"},
                    "Service": {
                      "ID": "n2-w1-query",
                      "Port": 7000,
                      "Meta": {"worker_id": "n2-w1"}
                    },
                    "Checks": [
                      {"CheckID": "service:n2-w1-query", "ServiceID": "n2-w1-query", "Status": "passing"}
                    ]
                  },
                  {
                    "Node": {"Node": "n3", "Address": "10.0.0.13"},
                    "Service": {
                      "ID": "n3-w1-query"
                    }
                  }
                ]
                """;
        List<ServiceHealth> results = HttpConsulHealthClient.parseResponse(payload);
        assertEquals(2, results.size());

        ServiceHealth partialMeta = results.get(0);
        assertEquals("n2-w1", partialMeta.workerId());
        assertEquals("n2", partialMeta.node());
        assertEquals("", partialMeta.design());
        assertEquals("10.0.0.12", partialMeta.address());
        assertEquals(7000, partialMeta.port());
        assertEquals(HealthStatus.PASSING, partialMeta.aggregateStatus());
        assertEquals(HealthStatus.PASSING, partialMeta.serviceCheckStatus());
        assertEquals(HealthStatus.UNKNOWN, partialMeta.nodeCheckStatus());

        ServiceHealth absentOptional = results.get(1);
        assertEquals("n3-w1", absentOptional.workerId());
        assertEquals("n3", absentOptional.node());
        assertEquals("", absentOptional.design());
        assertEquals("10.0.0.13", absentOptional.address());
        assertEquals(0, absentOptional.port());
        assertEquals(HealthStatus.UNKNOWN, absentOptional.aggregateStatus());
        assertTrue(absentOptional.checks().isEmpty());
    }

    @Test
    void returnsEmptyListForEmptyJsonArrayAndRejectsMalformedResponses() throws Exception {
        assertEquals(List.of(), HttpConsulHealthClient.parseResponse("[]"));

        for (String invalid : List.of("", "{broken", "{}", "[123]", "[{\"Node\":{}}]",
                "[{\"Service\":{\"ID\":\"a\"},\"Checks\":\"not-an-array\"}]",
                "[{\"Service\":{\"ID\":\"a\"},\"Checks\":[\"not-an-object\"]}]",
                "[{\"Service\":{\"ID\":\"a\",\"Port\":9999999999},\"Checks\":[]}]",
                "[{\"Service\":{\"ID\":\"a\",\"Port\":-1},\"Checks\":[]}]",
                "[{\"Service\":{\"ID\":\"a\",\"Port\":65536},\"Checks\":[]}]")) {
            ConsulQueryException error = assertThrows(
                    ConsulQueryException.class, () -> HttpConsulHealthClient.parseResponse(invalid));
            assertEquals(ConsulQueryException.Kind.INVALID_RESPONSE, error.kind());
        }
    }

    @Test
    void surfacesHttp500Http503TimeoutAndConnectionErrors() throws Exception {
        HttpServer err500 = startServer(500, "internal error", new AtomicReference<>(), new AtomicReference<>());
        HttpServer err503 = startServer(503, "no cluster leader", new AtomicReference<>(), new AtomicReference<>());

        CountDownLatch slowEntered = new CountDownLatch(1);
        CountDownLatch releaseSlow = new CountDownLatch(1);
        HttpServer slow = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        slow.createContext("/v1/health/service/", exchange -> {
            slowEntered.countDown();
            try {
                releaseSlow.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        slow.start();

        int unusedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            unusedPort = socket.getLocalPort();
        }

        try (HttpConsulHealthClient c500 = new HttpConsulHealthClient("http://127.0.0.1:" + err500.getAddress().getPort());
             HttpConsulHealthClient c503 = new HttpConsulHealthClient("http://127.0.0.1:" + err503.getAddress().getPort());
             HttpConsulHealthClient cSlow = new HttpConsulHealthClient(
                     "http://127.0.0.1:" + slow.getAddress().getPort(), Duration.ofMillis(200), Duration.ofMillis(120));
             HttpConsulHealthClient cDown = new HttpConsulHealthClient("http://127.0.0.1:" + unusedPort)) {

            ConsulQueryException ex500 = assertThrows(ConsulQueryException.class, c500::fetch);
            assertEquals(ConsulQueryException.Kind.HTTP_ERROR, ex500.kind());
            assertEquals(500, ex500.httpStatus());

            ConsulQueryException ex503 = assertThrows(ConsulQueryException.class, c503::fetch);
            assertEquals(ConsulQueryException.Kind.HTTP_ERROR, ex503.kind());
            assertEquals(503, ex503.httpStatus());

            ConsulQueryException exTimeout = assertThrows(ConsulQueryException.class, cSlow::fetch);
            assertTrue(slowEntered.await(5, TimeUnit.SECONDS));
            assertEquals(ConsulQueryException.Kind.TIMEOUT, exTimeout.kind());
            assertNull(exTimeout.httpStatus());

            ConsulQueryException exConn = assertThrows(ConsulQueryException.class, cDown::fetch);
            assertEquals(ConsulQueryException.Kind.CONNECTION_ERROR, exConn.kind());
            assertNull(exConn.httpStatus());
        } finally {
            releaseSlow.countDown();
            err500.stop(0);
            err503.stop(0);
            slow.stop(0);
        }
    }

    @Test
    void rejectsMissingOrInvalidConsulBaseUrlsWithoutAutodiscovery() {
        assertThrows(IllegalArgumentException.class, () -> new HttpConsulHealthClient(null));
        assertThrows(IllegalArgumentException.class, () -> new HttpConsulHealthClient("   "));
        assertThrows(IllegalArgumentException.class, () -> new HttpConsulHealthClient("ftp://10.0.0.11:8500"));
        assertThrows(IllegalArgumentException.class, () -> new HttpConsulHealthClient("http:///missing-host"));

        try (HttpConsulHealthClient client = new HttpConsulHealthClient("http://127.0.0.1:8500///")) {
            assertEquals("http://127.0.0.1:8500/v1/health/service/tarantino-query",
                    client.endpointUri(ConsulHealthClient.DEFAULT_SERVICE).toString());
            client.close();
        }
    }

    private static HttpServer startServer(
            int status, String body, AtomicReference<String> rawPath, AtomicReference<String> rawQuery)
            throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/health/service/", exchange -> {
            rawPath.set(exchange.getRequestURI().getRawPath());
            rawQuery.set(exchange.getRequestURI().getRawQuery());
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return server;
    }
}
