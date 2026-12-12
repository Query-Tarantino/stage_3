package org.ulpgc.tarantino.bench.faultload;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Immutable in-memory catalog of probes loaded once from {@code workload/expected/probes.json} (SPEC §8.4 and §9).
 *
 * <p>Validates the exact JSON schema produced by {@code bench oracle} ({@code {"queries": [{"query", "total",
 * "book_ids"}]}}) and rejects invalid JSON, missing fields or incomplete probe entries immediately on load.</p>
 */
public final class ProbeCatalog {

    private static final String QUERIES_FIELD = "queries";
    private static final String QUERY_FIELD = "query";
    private static final String TOTAL_FIELD = "total";
    private static final String BOOK_IDS_FIELD = "book_ids";

    private final List<ExpectedProbe> probes;

    private ProbeCatalog(List<ExpectedProbe> probes) {
        this.probes = probes;
    }

    /** Creates an immutable catalog from an explicit non-empty list of {@link ExpectedProbe} entries. */
    public static ProbeCatalog of(List<ExpectedProbe> probes) {
        Objects.requireNonNull(probes, "probes must not be null");
        if (probes.isEmpty()) {
            throw new IllegalArgumentException("At least one probe is required");
        }
        for (ExpectedProbe probe : probes) {
            Objects.requireNonNull(probe, "probe entry must not be null");
        }
        return new ProbeCatalog(List.copyOf(probes));
    }

    /** Loads and validates {@code probesJson} once from disk into memory. */
    public static ProbeCatalog load(Path probesJson) throws IOException {
        return load(probesJson, new ObjectMapper());
    }

    /** Loads and validates {@code probesJson} once from disk using an explicit {@link ObjectMapper}. */
    public static ProbeCatalog load(Path probesJson, ObjectMapper mapper) throws IOException {
        Objects.requireNonNull(probesJson, "probesJson must not be null");
        Objects.requireNonNull(mapper, "mapper must not be null");
        return parse(Files.readString(probesJson, StandardCharsets.UTF_8), mapper);
    }

    /** Parses and validates a {@code probes.json} payload string. */
    public static ProbeCatalog parse(String json) {
        return parse(json, new ObjectMapper());
    }

    /** Parses and validates a {@code probes.json} payload string using an explicit {@link ObjectMapper}. */
    public static ProbeCatalog parse(String json, ObjectMapper mapper) {
        Objects.requireNonNull(json, "json must not be null");
        Objects.requireNonNull(mapper, "mapper must not be null");
        JsonNode root;
        try {
            root = mapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Invalid probes JSON: " + e.getOriginalMessage(), e);
        }
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("probes.json root must be a JSON object");
        }
        JsonNode queriesNode = root.get(QUERIES_FIELD);
        if (queriesNode == null || !queriesNode.isArray() || queriesNode.isEmpty()) {
            throw new IllegalArgumentException("probes.json must contain a non-empty 'queries' array");
        }

        List<ExpectedProbe> parsed = new ArrayList<>(queriesNode.size());
        for (int i = 0; i < queriesNode.size(); i++) {
            parsed.add(parseProbe(queriesNode.get(i), i));
        }
        return new ProbeCatalog(List.copyOf(parsed));
    }

    /** Returns all loaded probes as an immutable list in file order. */
    public List<ExpectedProbe> probes() {
        return probes;
    }

    /** Number of probes in this catalog. */
    public int size() {
        return probes.size();
    }

    /** Returns the probe at {@code index}. */
    public ExpectedProbe get(int index) {
        return probes.get(index);
    }

    private static ExpectedProbe parseProbe(JsonNode node, int index) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("Probe at index " + index + " must be a JSON object");
        }
        JsonNode queryNode = node.get(QUERY_FIELD);
        if (queryNode == null || !queryNode.isTextual() || queryNode.asText().isBlank()) {
            throw new IllegalArgumentException("Probe at index " + index + " is missing a valid 'query'");
        }
        JsonNode totalNode = node.get(TOTAL_FIELD);
        if (totalNode == null || !totalNode.isIntegralNumber() || !totalNode.canConvertToInt()) {
            throw new IllegalArgumentException("Probe at index " + index + " is missing an integer 'total'");
        }
        JsonNode bookIdsNode = node.get(BOOK_IDS_FIELD);
        if (bookIdsNode == null || !bookIdsNode.isArray()) {
            throw new IllegalArgumentException("Probe at index " + index + " is missing a 'book_ids' array");
        }
        List<Integer> bookIds = new ArrayList<>(bookIdsNode.size());
        for (int j = 0; j < bookIdsNode.size(); j++) {
            JsonNode idNode = bookIdsNode.get(j);
            if (idNode == null || !idNode.isIntegralNumber() || !idNode.canConvertToInt()) {
                throw new IllegalArgumentException(
                        "Probe at index " + index + " has non-integer book_id at position " + j);
            }
            bookIds.add(idNode.intValue());
        }
        return new ExpectedProbe(queryNode.asText(), totalNode.intValue(), bookIds);
    }
}
