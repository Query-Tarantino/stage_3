package org.ulpgc.tarantino.bench.trace;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Strict reader and validator for {@code trace-cases.json}, producing {@link TraceCaseInput} entries for routing-trace
 * analysis (SPEC §4.1 and §12.4).
 *
 * <p>Reads an explicit file path without autodiscovery or directory scanning, uses a derived strict reader over
 * {@link TarantinoJson#mapper()} (rejecting trailing tokens and duplicate JSON object keys without mutating the shared
 * mapper, while ignoring unknown extra properties per SPEC §4.1), and validates required fields, strict JSON types,
 * canonical lowercase {@code kind}, {@code host:port} endpoints, ISO-8601 UTC instants with {@code Z}, case-kind
 * constraints, temporal ordering and logical uniqueness across {@code cases}.</p>
 */
public final class TraceCasesReader {

    public static final String FILE_NAME = "trace-cases.json";

    private static final String FIELD_CASES = "cases";
    private static final String FIELD_KIND = "kind";
    private static final String FIELD_REPETITION = "repetition";
    private static final String FIELD_COUNTED = "counted";
    private static final String FIELD_INSTANCE = "instance";
    private static final String FIELD_ENDPOINT = "endpoint";
    private static final String FIELD_COMMAND_AT = "command_at";
    private static final String FIELD_HEALTH_OK_AT = "health_ok_at";
    private static final String FIELD_READY_OK_AT = "ready_ok_at";
    private static final String FIELD_REJOIN_COMMAND_AT = "rejoin_command_at";
    private static final String FIELD_WINDOW_END_AT = "window_end_at";

    private static final char UTF8_BOM = '\uFEFF';
    private static final int MIN_PORT = 1;
    private static final int MAX_PORT = 65535;

    private record CountedCaseKey(int repetition, TraceCaseInput.CaseKind kind, String instance) {
    }

    private record UncountedCaseKey(
            int repetition,
            TraceCaseInput.CaseKind kind,
            String instance,
            Instant commandAt) {
    }

    private TraceCasesReader() {
    }

    /** Reads and validates {@code trace-cases.json} from an explicit path using {@link TarantinoJson#mapper()}. */
    public static List<TraceCaseInput> read(Path traceCasesJson) throws IOException {
        return read(traceCasesJson, TarantinoJson.mapper());
    }

    /** Reads and validates {@code trace-cases.json} from an explicit path using the supplied {@link ObjectMapper}. */
    public static List<TraceCaseInput> read(Path traceCasesJson, ObjectMapper mapper) throws IOException {
        Objects.requireNonNull(traceCasesJson, "traceCasesJson must not be null");
        Objects.requireNonNull(mapper, "mapper must not be null");
        String rawJson = Files.readString(traceCasesJson, StandardCharsets.UTF_8);
        try {
            return parse(rawJson, mapper);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(traceCasesJson + ": " + e.getMessage(), e);
        }
    }

    /** Parses and validates raw {@code trace-cases.json} text using {@link TarantinoJson#mapper()}. */
    public static List<TraceCaseInput> parse(String rawJson) throws IOException {
        return parse(rawJson, TarantinoJson.mapper());
    }

    /** Parses and validates raw {@code trace-cases.json} text using the supplied {@link ObjectMapper}. */
    public static List<TraceCaseInput> parse(String rawJson, ObjectMapper mapper) throws IOException {
        Objects.requireNonNull(rawJson, "rawJson must not be null");
        Objects.requireNonNull(mapper, "mapper must not be null");
        String normalized = stripBom(rawJson);
        JsonNode root = mapper.reader()
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .readTree(normalized);
        if (root == null || root.isMissingNode() || !root.isObject()) {
            throw new IllegalArgumentException(FILE_NAME + " root must be a JSON object");
        }

        JsonNode casesNode = root.get(FIELD_CASES);
        if (casesNode == null || casesNode.isNull()) {
            throw new IllegalArgumentException(FILE_NAME + " is missing required field '" + FIELD_CASES + "'");
        }
        if (!casesNode.isArray()) {
            throw new IllegalArgumentException(FILE_NAME + " field '" + FIELD_CASES + "' must be a JSON array");
        }
        if (casesNode.isEmpty()) {
            throw new IllegalArgumentException(FILE_NAME + " field '" + FIELD_CASES + "' must not be empty");
        }

        List<TraceCaseInput> parsed = new ArrayList<>(casesNode.size());
        Map<CountedCaseKey, Integer> seenCounted = new HashMap<>(casesNode.size());
        Map<UncountedCaseKey, Integer> seenUncounted = new HashMap<>();
        for (int index = 0; index < casesNode.size(); index++) {
            TraceCaseInput traceCase = parseCase(casesNode.get(index), index);
            checkUniqueness(traceCase, index, seenCounted, seenUncounted);
            parsed.add(traceCase);
        }
        return List.copyOf(parsed);
    }

    private static void checkUniqueness(
            TraceCaseInput traceCase,
            int index,
            Map<CountedCaseKey, Integer> seenCounted,
            Map<UncountedCaseKey, Integer> seenUncounted) {
        if (traceCase.counted()) {
            CountedCaseKey key = new CountedCaseKey(
                    traceCase.repetition(),
                    traceCase.kind(),
                    traceCase.instance());
            Integer previousIndex = seenCounted.putIfAbsent(key, index);
            if (previousIndex != null) {
                throw new IllegalArgumentException(
                        "Duplicate counted trace case at cases[" + index + "] (already defined at cases["
                                + previousIndex + "]): repetition=" + traceCase.repetition()
                                + ", kind=" + traceCase.kind()
                                + ", instance='" + traceCase.instance() + "'");
            }
            return;
        }
        UncountedCaseKey key = new UncountedCaseKey(
                traceCase.repetition(),
                traceCase.kind(),
                traceCase.instance(),
                traceCase.commandAt());
        Integer previousIndex = seenUncounted.putIfAbsent(key, index);
        if (previousIndex != null) {
            throw new IllegalArgumentException(
                    "Duplicate uncounted trace case at cases[" + index + "] (already defined at cases["
                            + previousIndex + "]): repetition=" + traceCase.repetition()
                            + ", kind=" + traceCase.kind()
                            + ", instance='" + traceCase.instance()
                            + "', command_at=" + traceCase.commandAt());
        }
    }

    private static TraceCaseInput parseCase(JsonNode node, int index) {
        String prefix = FIELD_CASES + "[" + index + "]";
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException(prefix + " must be a JSON object");
        }

        TraceCaseInput.CaseKind kind = parseKind(node, prefix);
        int repetition = parseRepetition(node, prefix);
        boolean counted = parseBoolean(node, FIELD_COUNTED, prefix);
        String instance = parseInstance(node, prefix);
        Optional<String> endpoint = parseEndpoint(node, prefix);
        Instant commandAt = parseRequiredInstant(node, FIELD_COMMAND_AT, prefix);
        Optional<Instant> healthOkAt = parseOptionalInstant(node, FIELD_HEALTH_OK_AT, prefix);
        Optional<Instant> readyOkAt = parseOptionalInstant(node, FIELD_READY_OK_AT, prefix);
        Optional<Instant> rejoinCommandAt = parseOptionalInstant(node, FIELD_REJOIN_COMMAND_AT, prefix);
        Optional<Instant> windowEndAt = parseOptionalInstant(node, FIELD_WINDOW_END_AT, prefix);

        validateKindConstraints(prefix, kind, healthOkAt, readyOkAt, rejoinCommandAt);
        validateTemporalOrdering(prefix, kind, commandAt, healthOkAt, readyOkAt, rejoinCommandAt, windowEndAt);

        return new TraceCaseInput(
                kind,
                repetition,
                counted,
                instance,
                endpoint,
                commandAt,
                healthOkAt,
                readyOkAt,
                rejoinCommandAt,
                windowEndAt);
    }

    private static TraceCaseInput.CaseKind parseKind(JsonNode node, String prefix) {
        String raw = requireNonBlankString(node, FIELD_KIND, prefix);
        return switch (raw) {
            case "join" -> TraceCaseInput.CaseKind.JOIN;
            case "leave" -> TraceCaseInput.CaseKind.LEAVE;
            case "recover" -> TraceCaseInput.CaseKind.RECOVER;
            case "role_move" -> TraceCaseInput.CaseKind.ROLE_MOVE;
            default -> throw new IllegalArgumentException(
                    prefix + "." + FIELD_KIND + " has unsupported value '" + raw
                            + "' (expected one of: join, leave, recover, role_move)");
        };
    }

    private static int parseRepetition(JsonNode node, String prefix) {
        JsonNode value = node.get(FIELD_REPETITION);
        if (value == null || value.isNull()) {
            throw new IllegalArgumentException(prefix + "." + FIELD_REPETITION + " is required");
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt()) {
            throw new IllegalArgumentException(
                    prefix + "." + FIELD_REPETITION + " must be a 32-bit integer");
        }
        int repetition = value.intValue();
        if (repetition < 1) {
            throw new IllegalArgumentException(
                    prefix + "." + FIELD_REPETITION + " must be >= 1, got: " + repetition);
        }
        return repetition;
    }

    private static boolean parseBoolean(JsonNode node, String field, String prefix) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            throw new IllegalArgumentException(prefix + "." + field + " is required");
        }
        if (!value.isBoolean()) {
            throw new IllegalArgumentException(prefix + "." + field + " must be a JSON boolean");
        }
        return value.booleanValue();
    }

    private static String parseInstance(JsonNode node, String prefix) {
        String raw = requireNonBlankString(node, FIELD_INSTANCE, prefix);
        if (containsWhitespace(raw)) {
            throw new IllegalArgumentException(
                    prefix + "." + FIELD_INSTANCE + " must not contain whitespace: '" + raw + "'");
        }
        return raw;
    }

    private static Optional<String> parseEndpoint(JsonNode node, String prefix) {
        JsonNode value = node.get(FIELD_ENDPOINT);
        if (value == null || value.isNull()) {
            return Optional.empty();
        }
        String fieldPath = prefix + "." + FIELD_ENDPOINT;
        if (!value.isTextual()) {
            throw new IllegalArgumentException(fieldPath + " must be a JSON string or null");
        }
        String raw = value.asText();
        if (raw.isBlank()) {
            throw new IllegalArgumentException(
                    fieldPath + " must not be blank (omit or set to null when absent)");
        }
        if (containsWhitespace(raw)) {
            throw new IllegalArgumentException(
                    fieldPath + " must not contain whitespace: '" + raw + "'");
        }
        validateHostPort(raw, fieldPath);
        return Optional.of(raw);
    }

    private static void validateHostPort(String raw, String fieldPath) {
        if (raw.contains("://") || raw.indexOf('/') >= 0 || raw.indexOf('?') >= 0
                || raw.indexOf('#') >= 0 || raw.indexOf('@') >= 0) {
            throw new IllegalArgumentException(
                    fieldPath + " must be in host:port format without scheme or path: '" + raw + "'");
        }
        String portText;
        if (raw.startsWith("[")) {
            int closeBracket = raw.indexOf(']');
            if (closeBracket <= 1 || closeBracket + 2 >= raw.length() || raw.charAt(closeBracket + 1) != ':') {
                throw new IllegalArgumentException(
                        fieldPath + " must be a valid [ipv6]:port endpoint: '" + raw + "'");
            }
            String ipv6Host = raw.substring(1, closeBracket);
            if (!isValidIpv6Literal(ipv6Host)) {
                throw new IllegalArgumentException(
                        fieldPath + " has invalid IPv6 host in endpoint: '" + raw + "'");
            }
            portText = raw.substring(closeBracket + 2);
        } else {
            if (raw.indexOf('[') >= 0 || raw.indexOf(']') >= 0) {
                throw new IllegalArgumentException(
                        fieldPath + " must be in host:port format: '" + raw + "'");
            }
            int colon = raw.indexOf(':');
            if (colon <= 0 || colon == raw.length() - 1 || raw.indexOf(':', colon + 1) >= 0) {
                throw new IllegalArgumentException(
                        fieldPath + " must be in host:port format: '" + raw + "'");
            }
            String host = raw.substring(0, colon);
            if (!isValidHostNameOrIpv4(host)) {
                throw new IllegalArgumentException(
                        fieldPath + " has invalid host in endpoint: '" + raw + "'");
            }
            portText = raw.substring(colon + 1);
        }
        validatePort(portText, raw, fieldPath);
    }

    private static boolean isValidHostNameOrIpv4(String host) {
        if (host.isEmpty() || host.startsWith(".") || host.endsWith(".")
                || host.startsWith("-") || host.endsWith("-") || host.contains("..")) {
            return false;
        }
        for (int i = 0; i < host.length(); i++) {
            char ch = host.charAt(i);
            boolean allowed = (ch >= 'a' && ch <= 'z')
                    || (ch >= 'A' && ch <= 'Z')
                    || (ch >= '0' && ch <= '9')
                    || ch == '.'
                    || ch == '-';
            if (!allowed) {
                return false;
            }
        }
        return true;
    }

    private static boolean isValidIpv6Literal(String host) {
        if (host.indexOf(':') < 0) {
            return false;
        }
        for (int i = 0; i < host.length(); i++) {
            char ch = host.charAt(i);
            boolean allowed = (ch >= '0' && ch <= '9')
                    || (ch >= 'a' && ch <= 'f')
                    || (ch >= 'A' && ch <= 'F')
                    || ch == ':'
                    || ch == '.';
            if (!allowed) {
                return false;
            }
        }
        return true;
    }

    private static void validatePort(String portText, String rawEndpoint, String fieldPath) {
        if (portText.isEmpty() || portText.charAt(0) == '0') {
            throw new IllegalArgumentException(
                    fieldPath + " port must be in " + MIN_PORT + ".." + MAX_PORT + ": '" + rawEndpoint + "'");
        }
        for (int i = 0; i < portText.length(); i++) {
            char ch = portText.charAt(i);
            if (ch < '0' || ch > '9') {
                throw new IllegalArgumentException(
                        fieldPath + " port must be numeric in " + MIN_PORT + ".." + MAX_PORT + ": '" + rawEndpoint + "'");
            }
        }
        int port;
        try {
            port = Integer.parseInt(portText);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    fieldPath + " port must be in " + MIN_PORT + ".." + MAX_PORT + ": '" + rawEndpoint + "'", e);
        }
        if (port < MIN_PORT || port > MAX_PORT) {
            throw new IllegalArgumentException(
                    fieldPath + " port must be in " + MIN_PORT + ".." + MAX_PORT + ": '" + rawEndpoint + "'");
        }
    }

    private static Instant parseRequiredInstant(JsonNode node, String field, String prefix) {
        String raw = requireNonBlankString(node, field, prefix);
        return parseUtcInstant(raw, prefix + "." + field);
    }

    private static Optional<Instant> parseOptionalInstant(JsonNode node, String field, String prefix) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return Optional.empty();
        }
        if (!value.isTextual()) {
            throw new IllegalArgumentException(
                    prefix + "." + field + " must be an ISO-8601 UTC string or null");
        }
        String raw = value.asText();
        if (raw.isBlank()) {
            throw new IllegalArgumentException(
                    prefix + "." + field + " must not be blank (omit or set to null when absent)");
        }
        return Optional.of(parseUtcInstant(raw, prefix + "." + field));
    }

    private static Instant parseUtcInstant(String raw, String fieldPath) {
        if (!raw.endsWith("Z")) {
            throw new IllegalArgumentException(
                    fieldPath + " must be a valid ISO-8601 UTC timestamp with 'Z': '" + raw + "'");
        }
        try {
            return Instant.parse(raw);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(
                    fieldPath + " must be a valid ISO-8601 UTC timestamp with 'Z': '" + raw + "'", e);
        }
    }

    private static void validateKindConstraints(
            String prefix,
            TraceCaseInput.CaseKind kind,
            Optional<Instant> healthOkAt,
            Optional<Instant> readyOkAt,
            Optional<Instant> rejoinCommandAt) {
        if (kind != TraceCaseInput.CaseKind.ROLE_MOVE && rejoinCommandAt.isPresent()) {
            throw new IllegalArgumentException(
                    prefix + "." + FIELD_REJOIN_COMMAND_AT + " is only valid for role_move cases, not " + kind);
        }
        if (kind == TraceCaseInput.CaseKind.LEAVE && healthOkAt.isPresent()) {
            throw new IllegalArgumentException(
                    prefix + "." + FIELD_HEALTH_OK_AT + " is not valid for leave cases");
        }
        if (kind == TraceCaseInput.CaseKind.LEAVE && readyOkAt.isPresent()) {
            throw new IllegalArgumentException(
                    prefix + "." + FIELD_READY_OK_AT + " is not valid for leave cases");
        }
        if (kind == TraceCaseInput.CaseKind.ROLE_MOVE && healthOkAt.isPresent()) {
            throw new IllegalArgumentException(
                    prefix + "." + FIELD_HEALTH_OK_AT + " is not valid for role_move cases");
        }
    }

    private static void validateTemporalOrdering(
            String prefix,
            TraceCaseInput.CaseKind kind,
            Instant commandAt,
            Optional<Instant> healthOkAt,
            Optional<Instant> readyOkAt,
            Optional<Instant> rejoinCommandAt,
            Optional<Instant> windowEndAt) {
        if (windowEndAt.isPresent() && windowEndAt.get().isBefore(commandAt)) {
            throw new IllegalArgumentException(
                    prefix + "." + FIELD_WINDOW_END_AT + " must not be before " + FIELD_COMMAND_AT);
        }
        if (rejoinCommandAt.isPresent() && rejoinCommandAt.get().isBefore(commandAt)) {
            throw new IllegalArgumentException(
                    prefix + "." + FIELD_REJOIN_COMMAND_AT + " must not be before " + FIELD_COMMAND_AT);
        }
        if (rejoinCommandAt.isPresent() && windowEndAt.isPresent()
                && rejoinCommandAt.get().isAfter(windowEndAt.get())) {
            throw new IllegalArgumentException(
                    prefix + "." + FIELD_REJOIN_COMMAND_AT + " must not be after " + FIELD_WINDOW_END_AT);
        }
        if (healthOkAt.isPresent() && healthOkAt.get().isBefore(commandAt)) {
            throw new IllegalArgumentException(
                    prefix + "." + FIELD_HEALTH_OK_AT + " must not be before " + FIELD_COMMAND_AT);
        }
        if (healthOkAt.isPresent() && windowEndAt.isPresent()
                && healthOkAt.get().isAfter(windowEndAt.get())) {
            throw new IllegalArgumentException(
                    prefix + "." + FIELD_HEALTH_OK_AT + " must not be after " + FIELD_WINDOW_END_AT);
        }
        if (readyOkAt.isPresent() && readyOkAt.get().isBefore(commandAt)) {
            throw new IllegalArgumentException(
                    prefix + "." + FIELD_READY_OK_AT + " must not be before " + FIELD_COMMAND_AT);
        }
        if (readyOkAt.isPresent() && windowEndAt.isPresent()
                && readyOkAt.get().isAfter(windowEndAt.get())) {
            throw new IllegalArgumentException(
                    prefix + "." + FIELD_READY_OK_AT + " must not be after " + FIELD_WINDOW_END_AT);
        }
        if (kind == TraceCaseInput.CaseKind.ROLE_MOVE
                && rejoinCommandAt.isPresent()
                && readyOkAt.isPresent()
                && readyOkAt.get().isBefore(rejoinCommandAt.get())) {
            throw new IllegalArgumentException(
                    prefix + "." + FIELD_READY_OK_AT + " must not be before " + FIELD_REJOIN_COMMAND_AT);
        }
    }

    private static String requireNonBlankString(JsonNode node, String field, String prefix) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            throw new IllegalArgumentException(prefix + "." + field + " is required");
        }
        if (!value.isTextual()) {
            throw new IllegalArgumentException(prefix + "." + field + " must be a JSON string");
        }
        String text = value.asText();
        if (text.isBlank()) {
            throw new IllegalArgumentException(prefix + "." + field + " must not be blank");
        }
        return text;
    }

    private static boolean containsWhitespace(String text) {
        return text.chars().anyMatch(Character::isWhitespace);
    }

    private static String stripBom(String text) {
        return !text.isEmpty() && text.charAt(0) == UTF8_BOM ? text.substring(1) : text;
    }
}
