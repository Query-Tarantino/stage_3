package org.ulpgc.tarantino.worker;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.crawler.model.book.StoredDocuments;
import org.ulpgc.tarantino.indexer.model.placement.GridStorage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlacementRoutesTest {

    private static final WorkerIdentity WORKER = new WorkerIdentity("n3-w1", "n3");
    private static final GridStorage STORAGE = new GridStorage(List.of("n1-w1", "n2-w1", "n3-w1"), true, 90, 702311,
            699845, 700, 700, 96.2, 95.8);
    private static final StoredDocuments STORED = new StoredDocuments(1411, 571204113);

    @Test
    void answersTheFieldsOfSection68InTheirOrder() {
        JsonNode placement = placement("grid", Optional.of(STORAGE));

        assertEquals(List.of("worker_id", "node", "design", "index_version", "heap_used_mb", "documents", "document_bytes",
                "local", "grid"), fieldNames(placement));
        assertEquals(List.of("n3-w1", "n3", "grid"),
                List.of(placement.get("worker_id").asText(), placement.get("node").asText(), placement.get("design").asText()));
        assertTrue(placement.get("heap_used_mb").asDouble() > 0);
    }

    @Test
    void reportsTheMembersStorageInDesignGridAndLeavesThePublishedCountsToQuery() throws IOException {
        JsonNode placement = placement("grid", Optional.of(STORAGE));

        assertEquals(TarantinoJson.mapper().readTree("""
                {"members": ["n1-w1", "n2-w1", "n3-w1"], "cluster_safe": true, "partitions_owned": 90,
                 "entries_owned": 702311, "entries_backup": 699845, "metadata_owned": 700, "metadata_backup": 700,
                 "owned_cost_mb": 96.2, "backup_cost_mb": 95.8, "published_entries_owned": null,
                 "published_postings_owned": null, "published_metadata_owned": null}"""), placement.get("grid"));
        assertTrue(placement.get("index_version").isNull());
    }

    @Test
    void reportsTheDocumentsOfItsNodesDatalakeAndTheirBytes() {
        JsonNode placement = placement("local", Optional.empty());

        assertEquals(List.of(1411L, 571204113L),
                List.of(placement.get("documents").asLong(), placement.get("document_bytes").asLong()));
    }

    @Test
    void hasNoGridPartInDesignLocal() {
        JsonNode placement = placement("local", Optional.empty());

        assertTrue(placement.get("grid").isNull());
        assertTrue(placement.get("local").isNull());
    }

    private static JsonNode placement(String design, Optional<GridStorage> storage) {
        PlacementRoutes routes = new PlacementRoutes(WORKER, design, () -> storage, () -> STORED, Runtime.getRuntime());
        try {
            return TarantinoJson.mapper().readTree(TarantinoJson.write(routes.placement(false)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
