package org.ulpgc.tarantino.worker;

import com.fasterxml.jackson.databind.JsonNode;
import io.javalin.Javalin;
import io.javalin.json.JavalinJackson;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.crawler.model.book.StoredDocuments;
import org.ulpgc.tarantino.indexer.model.placement.GridStorage;
import org.ulpgc.tarantino.query.model.QueryPlacement;
import org.ulpgc.tarantino.query.model.QueryPlacement.GridPublishedCounts;
import org.ulpgc.tarantino.query.model.QueryPlacement.LocalCounts;
import org.ulpgc.tarantino.query.model.QueryPlacement.TermPlacement;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlacementRoutesTest {

    private static final WorkerIdentity WORKER = new WorkerIdentity("n3-w1", "n3");
    private static final GridStorage STORAGE = new GridStorage(List.of("n1-w1", "n2-w1", "n3-w1"), true, 90, 702311,
            699845, 700, 700, 96.2, 95.8);
    private static final StoredDocuments STORED = new StoredDocuments(1411, 571204113);
    private static final String VERSION = "g1-b28-3f2a9c1e";

    @Test
    void answersTheFieldsOfSection68InTheirOrder() {
        JsonNode placement = placement("grid", Optional.of(STORAGE), QueryPlacement.EMPTY, term -> Optional.empty(), null);

        assertEquals(List.of("worker_id", "node", "design", "index_version", "heap_used_mb", "documents", "document_bytes",
                "local", "grid"), fieldNames(placement));
        assertEquals(List.of("n3-w1", "n3", "grid"),
                List.of(placement.get("worker_id").asText(), placement.get("node").asText(), placement.get("design").asText()));
        assertTrue(placement.get("heap_used_mb").asDouble() > 0);
    }

    @Test
    void reportsTheMembersStorageInDesignGridAndLeavesPublishedCountsNullWhenQueryInactive() throws IOException {
        JsonNode placement = placement("grid", Optional.of(STORAGE), QueryPlacement.EMPTY, term -> Optional.empty(), null);

        assertEquals(TarantinoJson.mapper().readTree("""
                {"members": ["n1-w1", "n2-w1", "n3-w1"], "cluster_safe": true, "partitions_owned": 90,
                 "entries_owned": 702311, "entries_backup": 699845, "metadata_owned": 700, "metadata_backup": 700,
                 "owned_cost_mb": 96.2, "backup_cost_mb": 95.8, "published_entries_owned": null,
                 "published_postings_owned": null, "published_metadata_owned": null}"""), placement.get("grid"));
        assertTrue(placement.get("index_version").isNull());
    }

    @Test
    void reportsPublishedGridCountsAndOptionalTermOverHttpInDesignGrid() throws Exception {
        QueryPlacement activeGrid = new QueryPlacement(VERSION, null, new GridPublishedCounts(702311, 4551220, 700));
        Function<String, Optional<TermPlacement>> termLookup = term -> Optional.of(new TermPlacement(term, 113, "n3-w1"));
        PlacementRoutes routes = new PlacementRoutes(WORKER, "grid", () -> Optional.of(STORAGE), () -> STORED,
                () -> activeGrid, termLookup, Runtime.getRuntime());

        Javalin app = Javalin.create(cfg -> cfg.jsonMapper(new JavalinJackson(TarantinoJson.mapper(), false)));
        routes.register(app);
        app.start(0);
        try {
            HttpClient client = HttpClient.newHttpClient();
            HttpResponse<String> baseResponse = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.port() + "/internal/placement")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, baseResponse.statusCode());
            JsonNode baseJson = TarantinoJson.mapper().readTree(baseResponse.body());
            assertEquals(VERSION, baseJson.get("index_version").asText());
            assertTrue(baseJson.get("local").isNull());
            assertFalse(baseJson.has("term"));
            assertEquals(702311L, baseJson.get("grid").get("published_entries_owned").asLong());
            assertEquals(4551220L, baseJson.get("grid").get("published_postings_owned").asLong());
            assertEquals(700L, baseJson.get("grid").get("published_metadata_owned").asLong());
            assertEquals(1411L, baseJson.get("documents").asLong());
            assertEquals(571204113L, baseJson.get("document_bytes").asLong());

            HttpResponse<String> termResponse = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.port() + "/internal/placement?term=love")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, termResponse.statusCode());
            JsonNode termJson = TarantinoJson.mapper().readTree(termResponse.body());
            assertEquals(
                    TarantinoJson.mapper().readTree("{\"term\":\"love\",\"partition\":113,\"owner\":\"n3-w1\"}"),
                    termJson.get("term"));
        } finally {
            app.stop();
        }
    }

    @Test
    void reportsLocalPlacementAndOmitsTermInDesignLocal() throws Exception {
        QueryPlacement activeLocal = new QueryPlacement(VERSION, new LocalCounts(28, 2809440, 18204881, 2800), null);
        PlacementRoutes routes = new PlacementRoutes(WORKER, "local", Optional::empty, () -> STORED,
                () -> activeLocal, term -> Optional.empty(), Runtime.getRuntime());

        Javalin app = Javalin.create(cfg -> cfg.jsonMapper(new JavalinJackson(TarantinoJson.mapper(), false)));
        routes.register(app);
        app.start(0);
        try {
            HttpClient client = HttpClient.newHttpClient();
            HttpResponse<String> response = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.port() + "/internal/placement?term=love")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode());
            JsonNode json = TarantinoJson.mapper().readTree(response.body());
            assertEquals(VERSION, json.get("index_version").asText());
            assertEquals(
                    TarantinoJson.mapper().readTree("{\"batches\":28,\"entries\":2809440,\"postings\":18204881,\"books\":2800}"),
                    json.get("local"));
            assertTrue(json.get("grid").isNull());
            assertFalse(json.has("term"));
            assertEquals(List.of(1411L, 571204113L),
                    List.of(json.get("documents").asLong(), json.get("document_bytes").asLong()));
        } finally {
            app.stop();
        }
    }

    @Test
    void reportsTheDocumentsOfItsNodesDatalakeAndTheirBytes() {
        JsonNode placement = placement("local", Optional.empty(), QueryPlacement.EMPTY, term -> Optional.empty(), null);

        assertEquals(List.of(1411L, 571204113L),
                List.of(placement.get("documents").asLong(), placement.get("document_bytes").asLong()));
    }

    @Test
    void hasNoGridPartInDesignLocal() {
        JsonNode placement = placement("local", Optional.empty(), QueryPlacement.EMPTY, term -> Optional.empty(), null);

        assertTrue(placement.get("grid").isNull());
        assertTrue(placement.get("local").isNull());
    }

    private static JsonNode placement(String design, Optional<GridStorage> storage, QueryPlacement query,
                                      Function<String, Optional<TermPlacement>> termLookup, String term) {
        PlacementRoutes routes = new PlacementRoutes(WORKER, design, () -> storage, () -> STORED,
                () -> query, termLookup, Runtime.getRuntime());
        try {
            return TarantinoJson.mapper().readTree(TarantinoJson.write(routes.placement(false, term)));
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
