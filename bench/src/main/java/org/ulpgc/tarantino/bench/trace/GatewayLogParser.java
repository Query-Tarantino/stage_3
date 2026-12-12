package org.ulpgc.tarantino.bench.trace;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;

/**
 * Streaming line-by-line parser for gateway logs ({@code gateway/<node>.log} and {@code gateway/<node>.log.gz})
 * containing nginx JSON access lines and {@code routing} lines (SPEC §4.8 and §12.3).
 *
 * <p>Unrecognized lines from other processes or log prefixes from {@code docker compose logs --timestamps} are skipped
 * cleanly without aborting the stream, while recognized access or routing records that are syntactically or
 * semantically invalid are reported explicitly as {@link MalformedRecord}.</p>
 */
public final class GatewayLogParser {

    private static final String GZIP_SUFFIX = ".gz";
    private static final String ROUTING_PREFIX = "routing ";
    private static final String NO_VALUE = "-";
    private static final String REDIRECT_SEPARATOR = " : ";
    private static final int NANOS_SHIFT = 9;
    private static final String KIND_ACCESS = "access";
    private static final String KIND_ROUTING = "routing";

    private static final List<String> ROUTING_KEYS = List.of("upstream", "members", "at", "gateway");

    private final ObjectMapper mapper;

    /** Creates a parser with a standard Jackson {@link ObjectMapper}. */
    public GatewayLogParser() {
        this(new ObjectMapper());
    }

    /** Creates a parser using an explicitly provided {@link ObjectMapper}. */
    public GatewayLogParser(ObjectMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
    }

    /** Outcome of parsing a single raw log line. */
    public sealed interface LineOutcome permits AccessOutcome, RoutingOutcome, IgnoredOutcome, MalformedOutcome {
    }

    /** Valid nginx JSON access entry. */
    public record AccessOutcome(GatewayAccessEntry entry) implements LineOutcome {
    }

    /** Valid gateway routing entry. */
    public record RoutingOutcome(GatewayRoutingEntry entry) implements LineOutcome {
    }

    /** Unrecognized line belonging to another process or non-event log output. */
    public record IgnoredOutcome() implements LineOutcome {
    }

    /** Recognized gateway record that failed validation or JSON parsing. */
    public record MalformedOutcome(MalformedRecord record) implements LineOutcome {
    }

    /** Diagnostic details of a recognized but invalid gateway log record. */
    public record MalformedRecord(long lineNumber, String kind, String reason, String rawLine) {
    }

    /** Counters produced by streaming a gateway log file line by line. */
    public record ParseSummary(
            long totalLines,
            long accessCount,
            long routingCount,
            long ignoredCount,
            long malformedCount) {
    }

    /** In-memory collection of parsed entries and malformed records for convenience callers. */
    public record ParseResult(
            List<GatewayAccessEntry> accessEntries,
            List<GatewayRoutingEntry> routingEntries,
            List<MalformedRecord> malformedRecords,
            ParseSummary summary) {
    }

    /**
     * Streams a plain {@code .log} or compressed {@code .log.gz} file line by line without loading the whole file into
     * memory.
     */
    public ParseSummary parseFile(
            Path file,
            Consumer<GatewayAccessEntry> accessConsumer,
            Consumer<GatewayRoutingEntry> routingConsumer,
            Consumer<MalformedRecord> malformedConsumer) throws IOException {
        Objects.requireNonNull(file, "file must not be null");
        Objects.requireNonNull(accessConsumer, "accessConsumer must not be null");
        Objects.requireNonNull(routingConsumer, "routingConsumer must not be null");
        Objects.requireNonNull(malformedConsumer, "malformedConsumer must not be null");

        long totalLines = 0;
        long accessCount = 0;
        long routingCount = 0;
        long ignoredCount = 0;
        long malformedCount = 0;

        try (BufferedReader reader = openReader(file)) {
            String line;
            while ((line = reader.readLine()) != null) {
                totalLines++;
                LineOutcome outcome = parseLine(line, totalLines);
                switch (outcome) {
                    case AccessOutcome(GatewayAccessEntry entry) -> {
                        accessCount++;
                        accessConsumer.accept(entry);
                    }
                    case RoutingOutcome(GatewayRoutingEntry entry) -> {
                        routingCount++;
                        routingConsumer.accept(entry);
                    }
                    case IgnoredOutcome() -> ignoredCount++;
                    case MalformedOutcome(MalformedRecord record) -> {
                        malformedCount++;
                        malformedConsumer.accept(record);
                    }
                }
            }
        }
        return new ParseSummary(totalLines, accessCount, routingCount, ignoredCount, malformedCount);
    }

    /** Convenience method that streams {@code file} and collects parsed entries and malformed diagnostics. */
    public ParseResult parseFile(Path file) throws IOException {
        List<GatewayAccessEntry> accessEntries = new ArrayList<>();
        List<GatewayRoutingEntry> routingEntries = new ArrayList<>();
        List<MalformedRecord> malformedRecords = new ArrayList<>();
        ParseSummary summary = parseFile(file, accessEntries::add, routingEntries::add, malformedRecords::add);
        return new ParseResult(
                List.copyOf(accessEntries),
                List.copyOf(routingEntries),
                List.copyOf(malformedRecords),
                summary);
    }

    /** Parses a single raw gateway log line, tolerating Docker Compose prefixes. */
    public LineOutcome parseLine(String rawLine) {
        return parseLine(rawLine, 0L);
    }

    private LineOutcome parseLine(String rawLine, long lineNumber) {
        if (rawLine == null || rawLine.isBlank()) {
            return new IgnoredOutcome();
        }
        String payload = stripDockerPrefix(rawLine);
        if (payload.isEmpty()) {
            return new IgnoredOutcome();
        }
        if (payload.startsWith("{")) {
            return parseAccessJson(payload, rawLine, lineNumber);
        }
        if (isRoutingCandidate(payload)) {
            return parseRoutingLine(payload, rawLine, lineNumber);
        }
        return new IgnoredOutcome();
    }

    private LineOutcome parseAccessJson(String payload, String rawLine, long lineNumber) {
        JsonNode root;
        try {
            root = mapper.readTree(payload);
        } catch (JsonProcessingException e) {
            return malformed(lineNumber, KIND_ACCESS, "Invalid JSON syntax: " + e.getOriginalMessage(), rawLine);
        }
        if (root == null || !root.isObject()) {
            return malformed(lineNumber, KIND_ACCESS, "Expected JSON object", rawLine);
        }
        Instant time;
        try {
            time = parseMsec(root.get("time"));
        } catch (IllegalArgumentException e) {
            return malformed(lineNumber, KIND_ACCESS, e.getMessage(), rawLine);
        }

        String requestId = requiredText(root, "request_id", true);
        if (requestId == null) {
            return malformed(lineNumber, KIND_ACCESS, "Missing or non-text field: request_id", rawLine);
        }
        String method = requiredText(root, "method", false);
        if (method == null) {
            return malformed(lineNumber, KIND_ACCESS, "Missing or blank field: method", rawLine);
        }
        String uri = requiredText(root, "uri", false);
        if (uri == null) {
            return malformed(lineNumber, KIND_ACCESS, "Missing or blank field: uri", rawLine);
        }
        JsonNode statusNode = root.get("status");
        if (statusNode == null || !statusNode.isIntegralNumber()) {
            return malformed(lineNumber, KIND_ACCESS, "Missing or non-integer field: status", rawLine);
        }
        int status = statusNode.intValue();
        if (status < 100 || status > 599) {
            return malformed(lineNumber, KIND_ACCESS, "Invalid HTTP status: " + status, rawLine);
        }

        String rawUpstreamAddr = requiredText(root, "upstream_addr", true);
        if (rawUpstreamAddr == null) {
            return malformed(lineNumber, KIND_ACCESS, "Missing or non-text field: upstream_addr", rawLine);
        }
        String rawUpstreamStatus = requiredText(root, "upstream_status", true);
        if (rawUpstreamStatus == null) {
            return malformed(lineNumber, KIND_ACCESS, "Missing or non-text field: upstream_status", rawLine);
        }
        JsonNode requestTimeNode = root.get("request_time");
        if (requestTimeNode == null || !requestTimeNode.isNumber()) {
            return malformed(lineNumber, KIND_ACCESS, "Missing or non-numeric field: request_time", rawLine);
        }
        double requestTime = requestTimeNode.asDouble();
        if (!Double.isFinite(requestTime) || requestTime < 0.0) {
            return malformed(lineNumber, KIND_ACCESS, "Invalid request_time: " + requestTime, rawLine);
        }
        String rawUpstreamResponseTime = requiredText(root, "upstream_response_time", true);
        if (rawUpstreamResponseTime == null) {
            return malformed(lineNumber, KIND_ACCESS, "Missing or non-text field: upstream_response_time", rawLine);
        }

        List<String> upstreamAddrs = parseUpstreamField(rawUpstreamAddr, true);
        List<String> upstreamStatuses = parseUpstreamField(rawUpstreamStatus, false);
        List<String> upstreamResponseTimes = parseUpstreamField(rawUpstreamResponseTime, false);

        return new AccessOutcome(new GatewayAccessEntry(
                time,
                requestId,
                method,
                uri,
                status,
                rawUpstreamAddr,
                rawUpstreamStatus,
                requestTime,
                rawUpstreamResponseTime,
                upstreamAddrs,
                upstreamStatuses,
                upstreamResponseTimes));
    }

    private LineOutcome parseRoutingLine(String payload, String rawLine, long lineNumber) {
        String[] tokens = payload.substring(ROUTING_PREFIX.length()).strip().split("\\s+");
        Map<String, String> fields = new LinkedHashMap<>();
        for (String token : tokens) {
            int eq = token.indexOf('=');
            if (eq <= 0) {
                return malformed(lineNumber, KIND_ROUTING, "Malformed key=value token: " + token, rawLine);
            }
            String key = token.substring(0, eq);
            String value = token.substring(eq + 1);
            fields.putIfAbsent(key, value);
        }
        for (String required : ROUTING_KEYS) {
            String value = fields.get(required);
            if (value == null || value.isBlank()) {
                return malformed(lineNumber, KIND_ROUTING, "Missing required field: " + required, rawLine);
            }
        }
        Instant at;
        try {
            at = Instant.parse(fields.get("at"));
        } catch (DateTimeParseException e) {
            return malformed(lineNumber, KIND_ROUTING, "Invalid timestamp in at: " + fields.get("at"), rawLine);
        }
        List<String> members;
        try {
            members = parseMembers(fields.get("members"));
        } catch (IllegalArgumentException e) {
            return malformed(lineNumber, KIND_ROUTING, e.getMessage(), rawLine);
        }
        return new RoutingOutcome(new GatewayRoutingEntry(
                fields.get("upstream"),
                members,
                at,
                fields.get("gateway")));
    }

    private static boolean isRoutingCandidate(String payload) {
        if (!payload.startsWith(ROUTING_PREFIX)) {
            return false;
        }
        String remainder = payload.substring(ROUTING_PREFIX.length()).stripLeading();
        for (String key : ROUTING_KEYS) {
            if (remainder.startsWith(key + "=")) {
                return true;
            }
        }
        return false;
    }

    private static List<String> parseMembers(String rawMembers) {
        if (NO_VALUE.equals(rawMembers)) {
            return List.of();
        }
        String[] parts = rawMembers.split(",", -1);
        List<String> members = new ArrayList<>(parts.length);
        for (String part : parts) {
            String trimmed = part.strip();
            if (trimmed.isEmpty() || NO_VALUE.equals(trimmed)) {
                throw new IllegalArgumentException("Invalid empty member in routing list: " + rawMembers);
            }
            members.add(trimmed);
        }
        return List.copyOf(members);
    }

    private static List<String> parseUpstreamField(String raw, boolean omitDashTokens) {
        String trimmed = raw.strip();
        if (trimmed.isEmpty() || NO_VALUE.equals(trimmed)) {
            return List.of();
        }
        String[] groups = trimmed.split(REDIRECT_SEPARATOR, -1);
        List<String> parsed = new ArrayList<>();
        for (String group : groups) {
            String cleanGroup = group.strip();
            if (cleanGroup.isEmpty() || NO_VALUE.equals(cleanGroup)) {
                continue;
            }
            for (String token : cleanGroup.split(",", -1)) {
                String cleanToken = token.strip();
                if (cleanToken.isEmpty()) {
                    continue;
                }
                if (omitDashTokens && NO_VALUE.equals(cleanToken)) {
                    continue;
                }
                parsed.add(cleanToken);
            }
        }
        return List.copyOf(parsed);
    }

    static Instant parseMsec(JsonNode timeNode) {
        if (timeNode == null || (!timeNode.isNumber() && !timeNode.isTextual())) {
            throw new IllegalArgumentException("Missing or invalid field: time");
        }
        BigDecimal decimal;
        try {
            decimal = timeNode.isNumber() ? timeNode.decimalValue() : new BigDecimal(timeNode.asText().strip());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid $msec timestamp: " + timeNode.asText(), e);
        }
        if (decimal.signum() < 0) {
            throw new IllegalArgumentException("Negative $msec timestamp: " + decimal);
        }
        BigDecimal wholeSeconds = decimal.setScale(0, RoundingMode.FLOOR);
        long seconds;
        long nanos;
        try {
            seconds = wholeSeconds.longValueExact();
            nanos = decimal.subtract(wholeSeconds)
                    .movePointRight(NANOS_SHIFT)
                    .setScale(0, RoundingMode.HALF_UP)
                    .longValueExact();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("Out-of-range $msec timestamp: " + decimal, e);
        }
        return Instant.ofEpochSecond(seconds, nanos);
    }

    private static String requiredText(JsonNode root, String field, boolean allowEmpty) {
        JsonNode node = root.get(field);
        if (node == null || !node.isTextual()) {
            return null;
        }
        String value = node.asText();
        if (!allowEmpty && value.isBlank()) {
            return null;
        }
        return value;
    }

    static String stripDockerPrefix(String rawLine) {
        String current = rawLine.strip();
        int pipe = current.indexOf('|');
        int brace = current.indexOf('{');
        int routing = current.indexOf(ROUTING_PREFIX);
        if (pipe > 0 && (brace < 0 || pipe < brace) && (routing < 0 || pipe < routing)) {
            String prefix = current.substring(0, pipe).strip();
            if (!prefix.isEmpty() && !prefix.contains(" ")) {
                current = current.substring(pipe + 1).stripLeading();
            }
        }
        int firstSpace = current.indexOf(' ');
        if (firstSpace > 0) {
            String firstToken = current.substring(0, firstSpace);
            if (isIsoInstantToken(firstToken)) {
                current = current.substring(firstSpace + 1).stripLeading();
            }
        }
        return current;
    }

    private static boolean isIsoInstantToken(String token) {
        if (token.length() < 20 || token.indexOf('T') < 0) {
            return false;
        }
        try {
            Instant.parse(token);
            return true;
        } catch (DateTimeParseException e) {
            return false;
        }
    }

    private static BufferedReader openReader(Path file) throws IOException {
        InputStream raw = Files.newInputStream(file);
        try {
            Path fileName = file.getFileName();
            boolean gzip = fileName != null
                    && fileName.toString().toLowerCase(Locale.ROOT).endsWith(GZIP_SUFFIX);
            InputStream decoded = gzip ? new GZIPInputStream(raw) : raw;
            return new BufferedReader(new InputStreamReader(decoded, StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            try {
                raw.close();
            } catch (IOException suppressed) {
                e.addSuppressed(suppressed);
            }
            throw e;
        }
    }

    private static MalformedOutcome malformed(long lineNumber, String kind, String reason, String rawLine) {
        return new MalformedOutcome(new MalformedRecord(lineNumber, kind, reason, rawLine));
    }
}
