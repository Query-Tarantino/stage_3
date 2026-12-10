package org.ulpgc.tarantino.bench.faultload;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Immutable in-memory catalog of normal search queries loaded once from {@code workload/queries.txt} (SPEC §8.4 and §9).
 *
 * <p>Follows the real {@code workload/queries.txt} format used by {@code bench oracle} and {@code SearchLoadGenerator}:
 * UTF-8 text where blank lines and lines starting with {@code #} are ignored, optional category prefixes before the
 * first {@code :} (such as {@code frequent: love} or {@code long: ship captain sea voyage}) are stripped, and both
 * file order and duplicate queries are preserved verbatim.</p>
 */
public final class WorkloadQueryCatalog {

    private static final String COMMENT_PREFIX = "#";
    private static final char UTF8_BOM = '\uFEFF';

    /** One parsed entry from {@code workload/queries.txt}, preserving its normalized query text and gateway path. */
    public record QueryEntry(String query, String path) {

        public QueryEntry {
            Objects.requireNonNull(query, "query must not be null");
            Objects.requireNonNull(path, "path must not be null");
            String trimmed = query.strip();
            if (trimmed.isEmpty()) {
                throw new IllegalArgumentException("query must not be blank");
            }
            if (path.isBlank() || !path.startsWith("/")) {
                throw new IllegalArgumentException("path must start with '/': " + path);
            }
            query = trimmed;
        }
    }

    private final List<QueryEntry> entries;
    private final List<String> paths;

    private WorkloadQueryCatalog(List<QueryEntry> entries) {
        this.entries = List.copyOf(entries);
        this.paths = entries.stream().map(QueryEntry::path).toList();
    }

    /** Creates an immutable catalog from an explicit non-empty list of raw query strings. */
    public static WorkloadQueryCatalog ofQueries(List<String> rawQueries) {
        Objects.requireNonNull(rawQueries, "rawQueries must not be null");
        if (rawQueries.isEmpty()) {
            throw new IllegalArgumentException("At least one query is required");
        }
        List<QueryEntry> parsed = new ArrayList<>(rawQueries.size());
        for (int i = 0; i < rawQueries.size(); i++) {
            String raw = rawQueries.get(i);
            if (raw == null || raw.isBlank()) {
                throw new IllegalArgumentException("Query at index " + i + " must not be null or blank");
            }
            String trimmed = raw.strip();
            parsed.add(new QueryEntry(trimmed, FaultLoadSample.documentsPath(trimmed)));
        }
        return new WorkloadQueryCatalog(parsed);
    }

    /** Reads and validates {@code queriesFile} once from disk using UTF-8 encoding. */
    public static WorkloadQueryCatalog load(Path queriesFile) throws IOException {
        Objects.requireNonNull(queriesFile, "queriesFile must not be null");
        if (!Files.exists(queriesFile)) {
            throw new java.nio.file.NoSuchFileException(
                    queriesFile.toString(), null, "Workload queries file does not exist");
        }
        if (!Files.isRegularFile(queriesFile)) {
            throw new IOException("Workload queries path is not a regular file: " + queriesFile);
        }
        List<String> lines = Files.readAllLines(queriesFile, StandardCharsets.UTF_8);
        return parseLines(lines);
    }

    /** Parses UTF-8 text content matching the {@code workload/queries.txt} format. */
    public static WorkloadQueryCatalog parse(String content) {
        Objects.requireNonNull(content, "content must not be null");
        return parseLines(content.lines().toList());
    }

    private static WorkloadQueryCatalog parseLines(List<String> lines) {
        List<QueryEntry> parsed = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            int lineNumber = i + 1;
            String rawLine = lines.get(i);
            if (i == 0 && !rawLine.isEmpty() && rawLine.charAt(0) == UTF8_BOM) {
                rawLine = rawLine.substring(1);
            }
            String trimmed = rawLine.strip();
            if (trimmed.isEmpty() || trimmed.startsWith(COMMENT_PREFIX)) {
                continue;
            }
            String queryText = extractQueryText(trimmed, lineNumber);
            parsed.add(new QueryEntry(queryText, FaultLoadSample.documentsPath(queryText)));
        }
        if (parsed.isEmpty()) {
            throw new IllegalArgumentException("Workload queries file contains no queries");
        }
        return new WorkloadQueryCatalog(parsed);
    }

    private static String extractQueryText(String trimmedLine, int lineNumber) {
        int colonIndex = trimmedLine.indexOf(':');
        if (colonIndex < 0) {
            return trimmedLine;
        }
        String category = trimmedLine.substring(0, colonIndex).strip();
        String query = trimmedLine.substring(colonIndex + 1).strip();
        if (category.isEmpty() || query.isEmpty()) {
            throw new IllegalArgumentException(
                    "Invalid categorized query at line " + lineNumber + ": '" + trimmedLine + "'");
        }
        return query;
    }

    /** Returns all parsed query entries in file order, preserving duplicates. */
    public List<QueryEntry> entries() {
        return entries;
    }

    /** Returns the pre-encoded {@code /documents/<words>} paths in file order, preserving duplicates. */
    public List<String> paths() {
        return paths;
    }

    /** Number of queries loaded in this catalog. */
    public int size() {
        return entries.size();
    }

    /** Returns the {@link QueryEntry} at {@code index}. */
    public QueryEntry get(int index) {
        return entries.get(index);
    }

    /** Builds a 4:1 {@link WorkloadSelector} combining this query catalog with {@code probeCatalog}. */
    public WorkloadSelector toSelector(ProbeCatalog probeCatalog) {
        return WorkloadSelector.queriesAndProbes(paths, probeCatalog);
    }

    /** Builds a normal-queries-only {@link WorkloadSelector} from this catalog. */
    public WorkloadSelector toQueriesOnlySelector() {
        return WorkloadSelector.queriesOnly(paths);
    }
}
