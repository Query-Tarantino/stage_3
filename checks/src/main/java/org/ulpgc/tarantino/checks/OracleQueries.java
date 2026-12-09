package org.ulpgc.tarantino.checks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Deterministic reader for oracle expected-query JSON files produced by {@code bench oracle}
 * ({@code workload/expected/*.json}, SPEC §9).
 */
final class OracleQueries {

    private static final ObjectMapper MAPPER = TarantinoJson.mapper();
    private static final String QUERIES = "queries";
    private static final String SEARCHES = "searches";
    private static final String QUERY = "query";
    private static final String PATH = "path";
    private static final String TOTAL = "total";
    private static final String BOOK_IDS = "book_ids";

    record ExpectedQuery(String query, int total, List<Integer> bookIds) {
        ExpectedQuery {
            if (query == null || query.isBlank()) {
                throw new IllegalArgumentException("Expected query string must not be blank");
            }
            if (total < 0) {
                throw new IllegalArgumentException("Expected total must be non-negative for query: " + query);
            }
            bookIds = List.copyOf(bookIds);
        }
    }

    private OracleQueries() {
    }

    static List<ExpectedQuery> read(Path file) throws IOException {
        JsonNode root = MAPPER.readTree(file.toFile());
        return parse(root);
    }

    static List<ExpectedQuery> parse(JsonNode root) {
        if (root == null || root.isNull()) {
            throw new IllegalArgumentException("Oracle file is empty");
        }
        List<ExpectedQuery> result = new ArrayList<>();
        if (root.isArray()) {
            parseArray(root, result);
        } else if (root.isObject()) {
            if (root.has(QUERIES)) {
                JsonNode node = root.get(QUERIES);
                if (node.isArray()) {
                    parseArray(node, result);
                } else if (node.isObject()) {
                    parseObjectMap(node, result);
                } else {
                    throw new IllegalArgumentException("Oracle 'queries' field must be an array or object");
                }
            } else if (root.has(SEARCHES) && root.get(SEARCHES).isObject()) {
                parseObjectMap(root.get(SEARCHES), result);
            } else {
                parseObjectMap(root, result);
            }
        } else {
            throw new IllegalArgumentException("Oracle JSON root must be an array or object");
        }
        if (result.isEmpty()) {
            throw new IllegalArgumentException("Oracle file contains no queries");
        }
        return List.copyOf(result);
    }

    private static void parseArray(JsonNode array, List<ExpectedQuery> out) {
        for (JsonNode entry : array) {
            if (!entry.isObject() || !entry.hasNonNull(QUERY)) {
                throw new IllegalArgumentException("Each oracle array entry must be an object with 'query'");
            }
            out.add(parseEntry(entry.get(QUERY).asText(), entry));
        }
    }

    private static void parseObjectMap(JsonNode mapNode, List<ExpectedQuery> out) {
        for (Map.Entry<String, JsonNode> entry : mapNode.properties()) {
            JsonNode value = entry.getValue();
            if (!value.isObject()) {
                throw new IllegalArgumentException("Oracle entry for '" + entry.getKey() + "' must be an object");
            }
            String queryText = value.hasNonNull(QUERY)
                    ? value.get(QUERY).asText()
                    : (value.hasNonNull(PATH) ? extractQueryFromPath(value.get(PATH).asText(), entry.getKey()) : entry.getKey());
            out.add(parseEntry(queryText, value));
        }
    }

    private static ExpectedQuery parseEntry(String query, JsonNode entry) {
        if (!entry.has(TOTAL) || !entry.get(TOTAL).isInt()) {
            throw new IllegalArgumentException("Oracle entry for '" + query + "' must have integer 'total'");
        }
        if (!entry.has(BOOK_IDS) || !entry.get(BOOK_IDS).isArray()) {
            throw new IllegalArgumentException("Oracle entry for '" + query + "' must have array 'book_ids'");
        }
        List<Integer> bookIds = new ArrayList<>();
        for (JsonNode idNode : entry.get(BOOK_IDS)) {
            if (!idNode.isInt()) {
                throw new IllegalArgumentException("Oracle 'book_ids' for '" + query + "' must contain integers");
            }
            bookIds.add(idNode.asInt());
        }
        return new ExpectedQuery(query, entry.get(TOTAL).asInt(), bookIds);
    }

    private static String extractQueryFromPath(String path, String fallback) {
        int qIndex = path.indexOf("q=");
        if (qIndex < 0) {
            return fallback;
        }
        String rest = path.substring(qIndex + 2);
        int amp = rest.indexOf('&');
        String raw = amp >= 0 ? rest.substring(0, amp) : rest;
        return java.net.URLDecoder.decode(raw, java.nio.charset.StandardCharsets.UTF_8);
    }
}
