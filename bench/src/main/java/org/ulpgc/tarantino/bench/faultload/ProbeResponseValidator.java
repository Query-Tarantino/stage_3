package org.ulpgc.tarantino.bench.faultload;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Validates an HTTP 200 search response body against an {@link ExpectedProbe} according to SPEC §6.3 and §8.4.
 *
 * <p>Compares strictly {@code total} and the exact ordered {@code book_id} sequence inside {@code results}. Extra
 * metadata fields ({@code query}, {@code title}, {@code author}, {@code language}, {@code year}, {@code filters}) are
 * ignored because SPEC §8.4 defines {@code incorrect_responses} solely over {@code total} and ordered
 * {@code book_id}s.</p>
 */
public final class ProbeResponseValidator {

    private static final String TOTAL_FIELD = "total";
    private static final String RESULTS_FIELD = "results";
    private static final String BOOK_ID_FIELD = "book_id";

    private final ObjectMapper mapper;

    /** Creates a validator backed by a standard Jackson {@link ObjectMapper}. */
    public ProbeResponseValidator() {
        this(new ObjectMapper());
    }

    /** Creates a validator using an explicitly provided {@link ObjectMapper}. */
    public ProbeResponseValidator(ObjectMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
    }

    /** Validates the JSON body of an HTTP 200 probe response against {@code expected}. */
    public ProbeValidationResult validate(ExpectedProbe expected, String responseBody) {
        Objects.requireNonNull(expected, "expected must not be null");
        if (responseBody == null || responseBody.isBlank()) {
            return ProbeValidationResult.invalidBody("Empty HTTP 200 probe response body");
        }
        JsonNode root;
        try {
            root = mapper.readTree(responseBody);
        } catch (JsonProcessingException e) {
            return ProbeValidationResult.invalidBody("Malformed probe JSON body: " + e.getOriginalMessage());
        }
        if (root == null || !root.isObject()) {
            return ProbeValidationResult.invalidBody("Probe JSON response must be an object");
        }
        JsonNode totalNode = root.get(TOTAL_FIELD);
        if (totalNode == null || !totalNode.isIntegralNumber() || !totalNode.canConvertToInt()) {
            return ProbeValidationResult.invalidBody("Probe JSON response is missing integer field 'total'");
        }
        int actualTotal = totalNode.intValue();
        JsonNode resultsNode = root.get(RESULTS_FIELD);
        if (resultsNode == null || !resultsNode.isArray()) {
            return ProbeValidationResult.invalidBody("Probe JSON response is missing array field 'results'");
        }

        List<Integer> actualBookIds = new ArrayList<>(resultsNode.size());
        for (int i = 0; i < resultsNode.size(); i++) {
            JsonNode item = resultsNode.get(i);
            if (item == null || !item.isObject()) {
                return ProbeValidationResult.invalidBody("Probe result element at index " + i + " is not a JSON object");
            }
            JsonNode idNode = item.get(BOOK_ID_FIELD);
            if (idNode == null || !idNode.isIntegralNumber() || !idNode.canConvertToInt()) {
                return ProbeValidationResult.invalidBody(
                        "Probe result element at index " + i + " is missing integer field 'book_id'");
            }
            actualBookIds.add(idNode.intValue());
        }

        boolean totalMatches = actualTotal == expected.total();
        boolean booksMatch = actualBookIds.equals(expected.bookIds());
        if (totalMatches && booksMatch) {
            return ProbeValidationResult.valid(actualTotal, actualBookIds);
        }
        if (!totalMatches && !booksMatch) {
            return ProbeValidationResult.mismatch(
                    ProbeValidationResult.Status.INCORRECT_TOTAL_AND_BOOK_IDS,
                    actualTotal,
                    actualBookIds,
                    "Expected total=" + expected.total() + " and book_ids=" + expected.bookIds()
                            + ", got total=" + actualTotal + " and book_ids=" + actualBookIds);
        }
        if (!totalMatches) {
            return ProbeValidationResult.mismatch(
                    ProbeValidationResult.Status.INCORRECT_TOTAL,
                    actualTotal,
                    actualBookIds,
                    "Expected total=" + expected.total() + ", got total=" + actualTotal);
        }
        return ProbeValidationResult.mismatch(
                ProbeValidationResult.Status.INCORRECT_BOOK_IDS,
                actualTotal,
                actualBookIds,
                "Expected book_ids=" + expected.bookIds() + ", got book_ids=" + actualBookIds);
    }
}
