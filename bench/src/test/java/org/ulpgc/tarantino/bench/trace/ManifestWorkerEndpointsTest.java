package org.ulpgc.tarantino.bench.trace;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ManifestWorkerEndpointsTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void extractsWorkerEndpointsFromSnakeCaseAndCamelCaseManifestsAndIgnoresNonWorkers(@TempDir Path tempDir)
            throws IOException {
        String manifest = """
                {
                  "run_id": "20261208-120000-routing-trace-local-2493b2b",
                  "nodes": [
                    {
                      "name": "n1",
                      "address": "10.0.0.11",
                      "processes": {
                        "worker": {
                          "replicas": 1,
                          "tarantino_variables": {
                            "TARANTINO_WORKER_ID": "n1-w1",
                            "TARANTINO_ADVERTISE_HOST": "10.0.0.11",
                            "TARANTINO_PORT": "7000"
                          }
                        },
                        "worker2": {
                          "replicas": 1,
                          "tarantinoVariables": {
                            "TARANTINO_ADVERTISE_HOST": "10.0.0.11"
                          }
                        },
                        "control": {
                          "replicas": 1,
                          "tarantino_variables": {
                            "TARANTINO_PORT": "7004"
                          }
                        },
                        "gateway": {
                          "replicas": 1,
                          "tarantino_variables": {}
                        }
                      }
                    },
                    {
                      "name": "n4",
                      "address": "10.0.0.14",
                      "processes": {
                        "worker": {
                          "replicas": 1,
                          "tarantino_variables": {}
                        },
                        "custom-worker-service": {
                          "replicas": 1,
                          "tarantino_variables": {
                            "TARANTINO_WORKER_ID": "n4-w3",
                            "TARANTINO_PORT": "7020"
                          }
                        }
                      }
                    }
                  ]
                }
                """;
        Path manifestFile = tempDir.resolve("manifest.json");
        Files.writeString(manifestFile, manifest, StandardCharsets.UTF_8);

        Map<String, String> endpoints = ManifestWorkerEndpoints.read(manifestFile);

        assertEquals(
                Map.of(
                        "n1-w1", "10.0.0.11:7000",
                        "n1-w2", "10.0.0.11:7010",
                        "n4-w1", "10.0.0.14:7000",
                        "n4-w3", "10.0.0.14:7020"),
                endpoints);
    }

    @Test
    void returnsEmptyMapWhenNodesAreAbsentOrEmpty() throws IOException {
        assertEquals(Map.of(), ManifestWorkerEndpoints.parse("{\"run_id\":\"dev-run\"}", mapper));
        assertEquals(Map.of(), ManifestWorkerEndpoints.parse("{\"nodes\":[]}", mapper));
        assertEquals(Map.of(), ManifestWorkerEndpoints.parse("{\"nodes\":[{\"name\":\"n1\"}]}", mapper));
    }

    @Test
    void acceptsIdenticalDuplicateWorkerEntriesAndRejectsConflictingDuplicates() throws IOException {
        String identical = """
                {
                  "nodes": [
                    {
                      "name": "n1",
                      "address": "10.0.0.11",
                      "processes": {
                        "worker": { "tarantino_variables": { "TARANTINO_WORKER_ID": "n1-w1", "TARANTINO_PORT": "7000" } },
                        "worker-copy": { "tarantino_variables": { "TARANTINO_WORKER_ID": "n1-w1", "TARANTINO_PORT": "7000" } }
                      }
                    }
                  ]
                }
                """;
        assertEquals(Map.of("n1-w1", "10.0.0.11:7000"), ManifestWorkerEndpoints.parse(identical, mapper));

        String conflicting = """
                {
                  "nodes": [
                    {
                      "name": "n1",
                      "address": "10.0.0.11",
                      "processes": {
                        "worker": { "tarantino_variables": { "TARANTINO_WORKER_ID": "n1-w1", "TARANTINO_PORT": "7000" } },
                        "worker2": { "tarantino_variables": { "TARANTINO_WORKER_ID": "n1-w1", "TARANTINO_PORT": "7010" } }
                      }
                    }
                  ]
                }
                """;
        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> ManifestWorkerEndpoints.parse(conflicting, mapper));
        assertTrue(error.getMessage().contains("Conflicting endpoints for worker 'n1-w1'"));
    }

    @Test
    void rejectsMissingHostInvalidPortAndMalformedManifestStructure() {
        String missingHost = """
                {
                  "nodes": [
                    {
                      "name": "n1",
                      "processes": {
                        "worker": { "tarantino_variables": {} }
                      }
                    }
                  ]
                }
                """;
        IllegalArgumentException noHostError = assertThrows(
                IllegalArgumentException.class,
                () -> ManifestWorkerEndpoints.parse(missingHost, mapper));
        assertTrue(noHostError.getMessage().contains("n1-w1"));

        String nonNumericPort = """
                {
                  "nodes": [
                    {
                      "name": "n1",
                      "address": "10.0.0.11",
                      "processes": {
                        "worker": { "tarantino_variables": { "TARANTINO_PORT": "not-a-port" } }
                      }
                    }
                  ]
                }
                """;
        IllegalArgumentException badPort = assertThrows(
                IllegalArgumentException.class,
                () -> ManifestWorkerEndpoints.parse(nonNumericPort, mapper));
        assertTrue(badPort.getMessage().contains("TARANTINO_PORT"));

        String outOfRangePort = """
                {
                  "nodes": [
                    {
                      "name": "n1",
                      "address": "10.0.0.11",
                      "processes": {
                        "worker": { "tarantino_variables": { "TARANTINO_PORT": "70000" } }
                      }
                    }
                  ]
                }
                """;
        IllegalArgumentException rangePort = assertThrows(
                IllegalArgumentException.class,
                () -> ManifestWorkerEndpoints.parse(outOfRangePort, mapper));
        assertTrue(rangePort.getMessage().contains("out of range"));

        assertThrows(IllegalArgumentException.class, () -> ManifestWorkerEndpoints.parse("[]", mapper));
        assertThrows(IllegalArgumentException.class, () -> ManifestWorkerEndpoints.parse("{\"nodes\":{}}", mapper));
        assertThrows(IllegalArgumentException.class, () -> ManifestWorkerEndpoints.parse("{\"nodes\":[{}]}", mapper));
        assertThrows(IllegalArgumentException.class, () -> ManifestWorkerEndpoints.parse("", mapper));

        String whitespaceHost = """
                {
                  "nodes": [
                    {
                      "name": "n1",
                      "address": "10.0.0.11 extra",
                      "processes": {
                        "worker": { "tarantino_variables": {} }
                      }
                    }
                  ]
                }
                """;
        IllegalArgumentException badHost = assertThrows(
                IllegalArgumentException.class,
                () -> ManifestWorkerEndpoints.parse(whitespaceHost, mapper));
        assertTrue(badHost.getMessage().contains("Invalid host"));
    }

    @Test
    void propagatesMissingFileErrorWhenManifestDoesNotExist(@TempDir Path tempDir) {
        assertThrows(IOException.class, () -> ManifestWorkerEndpoints.read(tempDir.resolve("missing-manifest.json")));
    }
}
