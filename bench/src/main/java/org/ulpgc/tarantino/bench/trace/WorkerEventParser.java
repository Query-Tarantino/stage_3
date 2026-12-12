package org.ulpgc.tarantino.bench.trace;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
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
import java.util.Set;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;

/**
 * Streaming line-by-line parser for structured worker {@code role} and {@code migration} log lines (SPEC §4.8).
 *
 * <p>Tolerates {@code docker compose logs --timestamps} and SLF4J logger prefixes while distinguishing unrecognized
 * log lines ({@link IgnoredOutcome}) from recognized {@code role}/{@code migration} records that are missing required
 * fields or have invalid types ({@link MalformedOutcome}).</p>
 */
public final class WorkerEventParser {

    private static final String GZIP_SUFFIX = ".gz";
    private static final String KIND_ROLE = "role";
    private static final String KIND_MIGRATION = "migration";

    private static final List<String> ROLE_REQUIRED_KEYS =
            List.of("name", "from", "to", "assignment", "at", "worker", "node");
    private static final Set<String> ROLE_RECOGNITION_KEYS = Set.of("name", "from", "to", "assignment");

    private static final List<String> MIGRATION_REQUIRED_KEYS =
            List.of("event", "planned", "completed", "took_ms", "at", "worker", "node");
    private static final Set<String> MIGRATION_RECOGNITION_KEYS = Set.of("event", "planned", "completed", "took_ms");

    /** Outcome of parsing one raw worker log line. */
    public sealed interface LineOutcome permits RoleOutcome, MigrationOutcome, IgnoredOutcome, MalformedOutcome {
    }

    /** Valid worker {@code role} lifecycle event. */
    public record RoleOutcome(RoleEvent event) implements LineOutcome {
    }

    /** Valid Hazelcast {@code migration} event. */
    public record MigrationOutcome(MigrationEvent event) implements LineOutcome {
    }

    /** Unrecognized line that is neither a {@code role} nor a {@code migration} record. */
    public record IgnoredOutcome() implements LineOutcome {
    }

    /** Recognized {@code role} or {@code migration} record that failed validation. */
    public record MalformedOutcome(MalformedRecord record) implements LineOutcome {
    }

    /** Diagnostic details of a recognized but invalid worker event line. */
    public record MalformedRecord(long lineNumber, String kind, String reason, String rawLine) {
    }

    /** Counters produced by streaming a worker log file line by line. */
    public record ParseSummary(
            long totalLines,
            long roleCount,
            long migrationCount,
            long ignoredCount,
            long malformedCount) {
    }

    /** In-memory collection of parsed worker events and malformed diagnostics for convenience callers. */
    public record ParseResult(
            List<RoleEvent> roleEvents,
            List<MigrationEvent> migrationEvents,
            List<MalformedRecord> malformedRecords,
            ParseSummary summary) {
    }

    /** Streams a plain {@code .log} or compressed {@code .log.gz} worker log file line by line. */
    public ParseSummary parseFile(
            Path file,
            Consumer<RoleEvent> roleConsumer,
            Consumer<MigrationEvent> migrationConsumer,
            Consumer<MalformedRecord> malformedConsumer) throws IOException {
        Objects.requireNonNull(file, "file must not be null");
        Objects.requireNonNull(roleConsumer, "roleConsumer must not be null");
        Objects.requireNonNull(migrationConsumer, "migrationConsumer must not be null");
        Objects.requireNonNull(malformedConsumer, "malformedConsumer must not be null");

        long totalLines = 0;
        long roleCount = 0;
        long migrationCount = 0;
        long ignoredCount = 0;
        long malformedCount = 0;

        try (BufferedReader reader = openReader(file)) {
            String line;
            while ((line = reader.readLine()) != null) {
                totalLines++;
                LineOutcome outcome = parseLine(line, totalLines);
                switch (outcome) {
                    case RoleOutcome(RoleEvent event) -> {
                        roleCount++;
                        roleConsumer.accept(event);
                    }
                    case MigrationOutcome(MigrationEvent event) -> {
                        migrationCount++;
                        migrationConsumer.accept(event);
                    }
                    case IgnoredOutcome() -> ignoredCount++;
                    case MalformedOutcome(MalformedRecord record) -> {
                        malformedCount++;
                        malformedConsumer.accept(record);
                    }
                }
            }
        }
        return new ParseSummary(totalLines, roleCount, migrationCount, ignoredCount, malformedCount);
    }

    /** Convenience method that streams {@code file} and collects parsed events and malformed diagnostics. */
    public ParseResult parseFile(Path file) throws IOException {
        List<RoleEvent> roles = new ArrayList<>();
        List<MigrationEvent> migrations = new ArrayList<>();
        List<MalformedRecord> malformed = new ArrayList<>();
        ParseSummary summary = parseFile(file, roles::add, migrations::add, malformed::add);
        return new ParseResult(List.copyOf(roles), List.copyOf(migrations), List.copyOf(malformed), summary);
    }

    /** Parses one raw worker log line, tolerating Docker Compose and SLF4J prefixes. */
    public LineOutcome parseLine(String rawLine) {
        return parseLine(rawLine, 0L);
    }

    private LineOutcome parseLine(String rawLine, long lineNumber) {
        if (rawLine == null || rawLine.isBlank()) {
            return new IgnoredOutcome();
        }
        String[] tokens = rawLine.strip().split("\\s+");
        for (int i = 0; i < tokens.length - 1; i++) {
            String keyword = tokens[i];
            String nextKey = keyOf(tokens[i + 1]);
            if (KIND_ROLE.equals(keyword) && nextKey != null && ROLE_RECOGNITION_KEYS.contains(nextKey)) {
                return parseRole(tokens, i + 1, rawLine, lineNumber);
            }
            if (KIND_MIGRATION.equals(keyword) && nextKey != null && MIGRATION_RECOGNITION_KEYS.contains(nextKey)) {
                return parseMigration(tokens, i + 1, rawLine, lineNumber);
            }
        }
        return new IgnoredOutcome();
    }

    private LineOutcome parseRole(String[] tokens, int startIndex, String rawLine, long lineNumber) {
        Map<String, String> fields;
        try {
            fields = parseKeyValues(tokens, startIndex);
        } catch (IllegalArgumentException e) {
            return malformed(lineNumber, KIND_ROLE, e.getMessage(), rawLine);
        }
        for (String required : ROLE_REQUIRED_KEYS) {
            String value = fields.get(required);
            if (value == null || value.isBlank()) {
                return malformed(lineNumber, KIND_ROLE, "Missing required field: " + required, rawLine);
            }
        }
        RoleEvent.State from;
        RoleEvent.State to;
        try {
            from = RoleEvent.State.parse(fields.get("from"));
            to = RoleEvent.State.parse(fields.get("to"));
        } catch (IllegalArgumentException e) {
            return malformed(lineNumber, KIND_ROLE, e.getMessage(), rawLine);
        }
        long assignment;
        try {
            assignment = Long.parseLong(fields.get("assignment"));
        } catch (NumberFormatException e) {
            return malformed(lineNumber, KIND_ROLE, "Invalid integer in assignment: " + fields.get("assignment"), rawLine);
        }
        if (assignment < 0L) {
            return malformed(lineNumber, KIND_ROLE, "Negative assignment: " + assignment, rawLine);
        }
        Instant at;
        try {
            at = Instant.parse(fields.get("at"));
        } catch (DateTimeParseException e) {
            return malformed(lineNumber, KIND_ROLE, "Invalid timestamp in at: " + fields.get("at"), rawLine);
        }
        return new RoleOutcome(new RoleEvent(
                fields.get("name"),
                from,
                to,
                assignment,
                at,
                fields.get("worker"),
                fields.get("node")));
    }

    private LineOutcome parseMigration(String[] tokens, int startIndex, String rawLine, long lineNumber) {
        Map<String, String> fields;
        try {
            fields = parseKeyValues(tokens, startIndex);
        } catch (IllegalArgumentException e) {
            return malformed(lineNumber, KIND_MIGRATION, e.getMessage(), rawLine);
        }
        for (String required : MIGRATION_REQUIRED_KEYS) {
            String value = fields.get(required);
            if (value == null || value.isBlank()) {
                return malformed(lineNumber, KIND_MIGRATION, "Missing required field: " + required, rawLine);
            }
        }
        int planned;
        int completed;
        long tookMillis;
        try {
            planned = Integer.parseInt(fields.get("planned"));
        } catch (NumberFormatException e) {
            return malformed(lineNumber, KIND_MIGRATION, "Invalid integer in planned: " + fields.get("planned"), rawLine);
        }
        try {
            completed = Integer.parseInt(fields.get("completed"));
        } catch (NumberFormatException e) {
            return malformed(lineNumber, KIND_MIGRATION, "Invalid integer in completed: " + fields.get("completed"), rawLine);
        }
        try {
            tookMillis = Long.parseLong(fields.get("took_ms"));
        } catch (NumberFormatException e) {
            return malformed(lineNumber, KIND_MIGRATION, "Invalid integer in took_ms: " + fields.get("took_ms"), rawLine);
        }
        if (planned < 0 || completed < 0 || tookMillis < 0L) {
            return malformed(lineNumber, KIND_MIGRATION, "Migration counters and took_ms must be non-negative", rawLine);
        }
        Instant finishedAt;
        try {
            finishedAt = Instant.parse(fields.get("at"));
        } catch (DateTimeParseException e) {
            return malformed(lineNumber, KIND_MIGRATION, "Invalid timestamp in at: " + fields.get("at"), rawLine);
        }
        return new MigrationOutcome(new MigrationEvent(
                fields.get("event"),
                planned,
                completed,
                tookMillis,
                finishedAt,
                fields.get("worker"),
                fields.get("node")));
    }

    private static Map<String, String> parseKeyValues(String[] tokens, int startIndex) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (int i = startIndex; i < tokens.length; i++) {
            String token = tokens[i];
            int eq = token.indexOf('=');
            if (eq <= 0) {
                throw new IllegalArgumentException("Malformed key=value token: " + token);
            }
            fields.putIfAbsent(token.substring(0, eq), token.substring(eq + 1));
        }
        return fields;
    }

    private static String keyOf(String token) {
        int eq = token.indexOf('=');
        return eq > 0 ? token.substring(0, eq) : null;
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
