package org.ulpgc.tarantino.checks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

import static java.net.HttpURLConnection.HTTP_OK;
import static org.ulpgc.tarantino.checks.ApiNames.DOCUMENTS_PATH;
import static org.ulpgc.tarantino.checks.ApiNames.INDEX_VERSION_HEADER;
import static org.ulpgc.tarantino.checks.ApiNames.LIMIT;
import static org.ulpgc.tarantino.checks.ApiNames.OFFSET;
import static org.ulpgc.tarantino.checks.ApiNames.RESULTS;
import static org.ulpgc.tarantino.checks.ApiNames.SEARCH;
import static org.ulpgc.tarantino.checks.ApiNames.TOTAL;

/**
 * Implements {@code checks documents <run dir>} (SPEC §6.1, §6.3 and §9): extracts every distinct {@code /documents/}
 * path from the run's gateway logs ({@code gateway/*.log.gz} or {@code *.log}), replays each path through the gateway
 * and as {@code /search?q=} against every ready worker, verifies HTTP 200 and answer equality on the same
 * {@code index_version}, and writes {@code documents.json}.
 */
final class DocumentsCommand {

    static final String OUTPUT_FILENAME = "documents.json";

    private static final Logger LOGGER = LoggerFactory.getLogger(DocumentsCommand.class);
    private static final ObjectMapper MAPPER = TarantinoJson.mapper();
    private static final String GATEWAY_DIR = "gateway";
    private static final String URI_FIELD = "uri";

    record PathComparison(
            String path,
            String searchPath,
            boolean passed,
            EquivalenceCommand.FailureKind failureKind,
            Integer total,
            Map<String, String> versionsByTarget,
            String detail) {
    }

    record DocumentsReport(
            String runDir,
            String indexVersion,
            boolean passed,
            EquivalenceCommand.FailureKind failureKind,
            String failureDetail,
            int pathsChecked,
            List<String> instances,
            List<PathComparison> comparisons) {
    }

    private final CheckedClient client;
    private final String publicUrl;
    private final WorkerDiscovery discovery;

    DocumentsCommand(CheckedClient client, String publicUrl, String operationalUrl) {
        this.client = client;
        this.publicUrl = publicUrl;
        this.discovery = new WorkerDiscovery(client, operationalUrl);
    }

    DocumentsReport run(Path runDir, Path outputFile) throws IOException, InterruptedException {
        List<String> distinctPaths;
        try {
            distinctPaths = extractDocumentPaths(runDir);
        } catch (IOException failure) {
            DocumentsReport report = new DocumentsReport(
                    runDir.toString(), null, false, EquivalenceCommand.FailureKind.INFRASTRUCTURE_ERROR,
                    failure.getMessage(), 0, List.of(), List.of());
            writeReport(outputFile, report);
            return report;
        }
        if (distinctPaths.isEmpty()) {
            DocumentsReport report = new DocumentsReport(
                    runDir.toString(), null, false, EquivalenceCommand.FailureKind.FUNCTIONAL_MISMATCH,
                    "No /documents/ paths found in gateway logs under " + runDir.resolve(GATEWAY_DIR),
                    0, List.of(), List.of());
            writeReport(outputFile, report);
            return report;
        }

        List<WorkerDiscovery.ReadyWorker> readyWorkers;
        try {
            readyWorkers = discovery.readyQueryWorkers();
        } catch (IOException | AssertionError failure) {
            DocumentsReport report = new DocumentsReport(
                    runDir.toString(), null, false, EquivalenceCommand.FailureKind.INFRASTRUCTURE_ERROR,
                    "Failed to discover ready query workers: " + failure.getMessage(),
                    0, List.of(), List.of());
            writeReport(outputFile, report);
            return report;
        }
        if (readyWorkers.isEmpty()) {
            DocumentsReport report = new DocumentsReport(
                    runDir.toString(), null, false, EquivalenceCommand.FailureKind.INFRASTRUCTURE_ERROR,
                    "No ready query instances available",
                    0, List.of(), List.of());
            writeReport(outputFile, report);
            return report;
        }

        Set<String> versions = new LinkedHashSet<>();
        List<String> instanceIds = new ArrayList<>();
        for (WorkerDiscovery.ReadyWorker worker : readyWorkers) {
            versions.add(worker.indexVersion());
            instanceIds.add(worker.worker().workerId());
        }
        if (versions.size() != 1) {
            DocumentsReport report = new DocumentsReport(
                    runDir.toString(), null, false, EquivalenceCommand.FailureKind.FUNCTIONAL_MISMATCH,
                    "Ready instances disagree on index_version: " + versions,
                    0, List.copyOf(instanceIds), List.of());
            writeReport(outputFile, report);
            return report;
        }
        String expectedVersion = versions.iterator().next();

        List<PathComparison> comparisons = new ArrayList<>();
        for (String documentPath : distinctPaths) {
            PathComparison comparison = comparePath(documentPath, expectedVersion, readyWorkers);
            comparisons.add(comparison);
            if (!comparison.passed()) {
                DocumentsReport failed = new DocumentsReport(
                        runDir.toString(), expectedVersion, false, comparison.failureKind(), comparison.detail(),
                        comparisons.size(), List.copyOf(instanceIds), List.copyOf(comparisons));
                writeReport(outputFile, failed);
                return failed;
            }
        }

        DocumentsReport passed = new DocumentsReport(
                runDir.toString(), expectedVersion, true, EquivalenceCommand.FailureKind.NONE, null,
                comparisons.size(), List.copyOf(instanceIds), List.copyOf(comparisons));
        writeReport(outputFile, passed);
        LOGGER.info("Verified {} distinct /documents/ paths across gateway and {} ready worker(s) on {}",
                comparisons.size(), readyWorkers.size(), expectedVersion);
        return passed;
    }

    static List<String> extractDocumentPaths(Path runDir) throws IOException {
        Path gatewayDir = runDir.resolve(GATEWAY_DIR);
        if (!Files.isDirectory(gatewayDir)) {
            throw new IOException("Gateway logs directory not found: " + gatewayDir);
        }
        List<Path> logFiles;
        try (Stream<Path> listing = Files.list(gatewayDir)) {
            logFiles = listing
                    .filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString();
                        return name.endsWith(".log") || name.endsWith(".log.gz");
                    })
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .toList();
        }
        if (logFiles.isEmpty()) {
            throw new IOException("No gateway log files (*.log or *.log.gz) found in " + gatewayDir);
        }
        Set<String> paths = new TreeSet<>();
        for (Path logFile : logFiles) {
            readDocumentPathsFromLog(logFile, paths);
        }
        return List.copyOf(paths);
    }

    static String toSearchPath(String documentPath) {
        if (documentPath == null || !documentPath.startsWith(DOCUMENTS_PATH)) {
            throw new IllegalArgumentException("Expected path starting with " + DOCUMENTS_PATH + ": " + documentPath);
        }
        int queryIndex = documentPath.indexOf('?');
        String cleanPath = queryIndex >= 0 ? documentPath.substring(0, queryIndex) : documentPath;
        String words = cleanPath.substring(DOCUMENTS_PATH.length());
        return SEARCH + "?q=" + words;
    }

    /**
     * Reads the access lines of one gateway log from their first brace, so the service and instant that
     * {@code docker compose logs --timestamps} puts before each line, as the collected logs carry them, are skipped.
     */
    private static void readDocumentPathsFromLog(Path logFile, Set<String> out) throws IOException {
        try (BufferedReader reader = openLogReader(logFile)) {
            String line;
            while ((line = reader.readLine()) != null) {
                int json = line.indexOf('{');
                if (json < 0) {
                    continue;
                }
                JsonNode node;
                try {
                    node = MAPPER.readTree(line.substring(json));
                } catch (IOException ignored) {
                    continue;
                }
                if (node.hasNonNull(URI_FIELD)) {
                    String uri = node.get(URI_FIELD).asText();
                    int queryIndex = uri.indexOf('?');
                    String cleanUri = queryIndex >= 0 ? uri.substring(0, queryIndex) : uri;
                    if (cleanUri.startsWith(DOCUMENTS_PATH) && cleanUri.length() > DOCUMENTS_PATH.length()) {
                        out.add(cleanUri);
                    }
                }
            }
        }
    }

    private static BufferedReader openLogReader(Path file) throws IOException {
        if (file.getFileName().toString().endsWith(".gz")) {
            return new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(file)), StandardCharsets.UTF_8));
        }
        return Files.newBufferedReader(file, StandardCharsets.UTF_8);
    }

    private PathComparison comparePath(
            String documentPath,
            String expectedVersion,
            List<WorkerDiscovery.ReadyWorker> readyWorkers) throws InterruptedException {
        String searchPath = toSearchPath(documentPath);
        Map<String, String> versions = new LinkedHashMap<>();

        CheckedClient.Response gatewayResponse;
        try {
            gatewayResponse = client.getRaw(publicUrl + documentPath);
        } catch (IOException transportError) {
            return new PathComparison(documentPath, searchPath, false, EquivalenceCommand.FailureKind.INFRASTRUCTURE_ERROR,
                    null, versions, "Gateway transport failure for " + documentPath + ": " + transportError.getMessage());
        }
        PathComparison gatewayFailure = validateAnswer("gateway", documentPath, searchPath, expectedVersion, gatewayResponse, versions);
        if (gatewayFailure != null) {
            return gatewayFailure;
        }
        JsonNode gatewayJson = gatewayResponse.json();

        for (WorkerDiscovery.ReadyWorker worker : readyWorkers) {
            String workerId = worker.worker().workerId();
            CheckedClient.Response workerResponse;
            try {
                workerResponse = client.getRaw(worker.worker().baseUrl() + searchPath);
            } catch (IOException transportError) {
                return new PathComparison(documentPath, searchPath, false, EquivalenceCommand.FailureKind.INFRASTRUCTURE_ERROR,
                        gatewayJson.get(TOTAL).asInt(), versions,
                        workerId + " transport failure for " + searchPath + ": " + transportError.getMessage());
            }
            PathComparison workerFailure = validateAnswer(workerId, documentPath, searchPath, expectedVersion, workerResponse, versions);
            if (workerFailure != null) {
                return workerFailure;
            }
            JsonNode workerJson = workerResponse.json();
            if (!sameSearchPayload(gatewayJson, workerJson)) {
                return new PathComparison(documentPath, searchPath, false, EquivalenceCommand.FailureKind.FUNCTIONAL_MISMATCH,
                        gatewayJson.get(TOTAL).asInt(), versions,
                        "Answer mismatch between gateway " + documentPath + " and " + workerId + " " + searchPath);
            }
        }
        return new PathComparison(
                documentPath, searchPath, true, EquivalenceCommand.FailureKind.NONE,
                gatewayJson.get(TOTAL).asInt(), Map.copyOf(versions), null);
    }

    private static PathComparison validateAnswer(
            String target,
            String documentPath,
            String searchPath,
            String expectedVersion,
            CheckedClient.Response response,
            Map<String, String> versions) {
        if (response.status() != HTTP_OK) {
            return new PathComparison(documentPath, searchPath, false, EquivalenceCommand.FailureKind.HTTP_ERROR,
                    null, Map.copyOf(versions),
                    target + " returned HTTP " + response.status() + " for " + documentPath);
        }
        try {
            Stage3HeaderChecks.assertPublicOkHeaders(response, false, target + " " + documentPath);
        } catch (AssertionError headerError) {
            return new PathComparison(documentPath, searchPath, false, EquivalenceCommand.FailureKind.HTTP_ERROR,
                    null, Map.copyOf(versions), headerError.getMessage());
        }
        String version = response.header(INDEX_VERSION_HEADER);
        versions.put(target, version);
        if (!expectedVersion.equals(version)) {
            return new PathComparison(documentPath, searchPath, false, EquivalenceCommand.FailureKind.FUNCTIONAL_MISMATCH,
                    null, Map.copyOf(versions),
                    target + " answered on index_version " + version + " instead of " + expectedVersion);
        }
        JsonNode json = response.json();
        if (json == null || !json.has(TOTAL) || !json.has(OFFSET) || !json.has(LIMIT) || !json.has(RESULTS)) {
            return new PathComparison(documentPath, searchPath, false, EquivalenceCommand.FailureKind.HTTP_ERROR,
                    null, Map.copyOf(versions),
                    target + " returned malformed search JSON payload for " + documentPath);
        }
        return null;
    }

    static boolean sameSearchPayload(JsonNode first, JsonNode second) {
        return first.get(TOTAL).asInt() == second.get(TOTAL).asInt()
                && first.get(OFFSET).asInt() == second.get(OFFSET).asInt()
                && first.get(LIMIT).asInt() == second.get(LIMIT).asInt()
                && first.get(RESULTS).equals(second.get(RESULTS));
    }

    private static void writeReport(Path outputFile, DocumentsReport report) throws IOException {
        Path parent = outputFile.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(outputFile.toFile(), report);
    }
}
