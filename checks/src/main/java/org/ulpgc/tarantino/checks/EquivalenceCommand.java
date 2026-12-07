package org.ulpgc.tarantino.checks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static java.net.HttpURLConnection.HTTP_OK;
import static org.ulpgc.tarantino.checks.ApiNames.INDEX_VERSION_HEADER;
import static org.ulpgc.tarantino.checks.ApiNames.RESULTS;
import static org.ulpgc.tarantino.checks.ApiNames.SEARCH;
import static org.ulpgc.tarantino.checks.ApiNames.TOTAL;

/**
 * Implements {@code checks equivalence <expected-queries.json>} (SPEC §9): verifies that every ready query worker
 * and the gateway share the same {@code index_version} and return the exact {@code total} and ordered {@code book_ids}
 * across all pages of {@code limit=100}, writing {@code equivalence.json}.
 */
final class EquivalenceCommand {

    static final int PAGE_LIMIT = 100;
    static final Path DEFAULT_OUTPUT = Path.of("equivalence.json");

    private static final Logger LOGGER = LoggerFactory.getLogger(EquivalenceCommand.class);
    private static final ObjectMapper MAPPER = TarantinoJson.mapper();

    enum FailureKind {
        NONE,
        FUNCTIONAL_MISMATCH,
        HTTP_ERROR,
        INFRASTRUCTURE_ERROR
    }

    record QueryComparison(
            String query,
            boolean passed,
            FailureKind failureKind,
            int expectedTotal,
            Integer actualTotal,
            String indexVersion,
            String detail) {
    }

    record TargetReport(
            String target,
            String url,
            String indexVersion,
            boolean passed,
            List<QueryComparison> queries) {
    }

    record EquivalenceReport(
            String oracleFile,
            String indexVersion,
            boolean passed,
            FailureKind failureKind,
            String failureDetail,
            int expectedQueryCount,
            List<WorkerDiscovery.NotReadyWorker> notReadyWorkers,
            List<TargetReport> targets) {
    }

    private final CheckedClient client;
    private final String publicUrl;
    private final WorkerDiscovery discovery;

    EquivalenceCommand(CheckedClient client, String publicUrl, String operationalUrl) {
        this(client, publicUrl, new WorkerDiscovery(client, operationalUrl));
    }

    EquivalenceCommand(CheckedClient client, String publicUrl, WorkerDiscovery discovery) {
        this.client = client;
        this.publicUrl = publicUrl;
        this.discovery = discovery;
    }

    EquivalenceReport run(Path oracleFile, Path outputFile) throws IOException, InterruptedException {
        List<OracleQueries.ExpectedQuery> expectedQueries = OracleQueries.read(oracleFile);
        WorkerDiscovery.DiscoveryResult discovered;
        try {
            discovered = discovery.discoverQueryWorkers();
        } catch (IOException | AssertionError failure) {
            EquivalenceReport report = new EquivalenceReport(
                    oracleFile.toString(), null, false, FailureKind.INFRASTRUCTURE_ERROR,
                    "Failed to discover ready query workers: " + failure.getMessage(),
                    expectedQueries.size(), List.of(), List.of());
            writeReport(outputFile, report);
            return report;
        }
        List<WorkerDiscovery.ReadyWorker> readyWorkers = discovered.ready();
        List<WorkerDiscovery.NotReadyWorker> notReadyWorkers = discovered.notReady();
        if (readyWorkers.isEmpty()) {
            EquivalenceReport report = new EquivalenceReport(
                    oracleFile.toString(), null, false, FailureKind.INFRASTRUCTURE_ERROR,
                    "No ready query instances reported by /control/workers and /ready/query",
                    expectedQueries.size(), notReadyWorkers, List.of());
            writeReport(outputFile, report);
            return report;
        }

        String publishedVersion;
        try {
            publishedVersion = discovery.requirePublishedIndexVersion();
        } catch (IOException failure) {
            EquivalenceReport report = new EquivalenceReport(
                    oracleFile.toString(), null, false, FailureKind.INFRASTRUCTURE_ERROR,
                    "Failed to read published index_version from /index/status: " + failure.getMessage(),
                    expectedQueries.size(), notReadyWorkers, List.of());
            writeReport(outputFile, report);
            return report;
        }

        Set<String> observedVersions = new LinkedHashSet<>();
        for (WorkerDiscovery.ReadyWorker readyWorker : readyWorkers) {
            observedVersions.add(readyWorker.indexVersion());
        }
        if (observedVersions.size() != 1) {
            EquivalenceReport report = new EquivalenceReport(
                    oracleFile.toString(), null, false, FailureKind.FUNCTIONAL_MISMATCH,
                    "Ready instances disagree on index_version: " + observedVersions
                            + " (/index/status reports " + publishedVersion + ")",
                    expectedQueries.size(), notReadyWorkers, List.of());
            writeReport(outputFile, report);
            return report;
        }
        String expectedIndexVersion = observedVersions.iterator().next();
        if (!publishedVersion.equals(expectedIndexVersion)) {
            EquivalenceReport report = new EquivalenceReport(
                    oracleFile.toString(), expectedIndexVersion, false, FailureKind.FUNCTIONAL_MISMATCH,
                    "Ready instances index_version " + expectedIndexVersion
                            + " differs from /index/status index_version " + publishedVersion,
                    expectedQueries.size(), notReadyWorkers, List.of());
            writeReport(outputFile, report);
            return report;
        }

        List<TargetReport> targetReports = new ArrayList<>();
        for (WorkerDiscovery.ReadyWorker readyWorker : readyWorkers) {
            targetReports.add(checkTarget(
                    readyWorker.worker().workerId(),
                    readyWorker.worker().baseUrl(),
                    expectedIndexVersion,
                    expectedQueries));
        }
        targetReports.add(checkTarget("gateway", publicUrl, expectedIndexVersion, expectedQueries));

        boolean allPassed = targetReports.stream().allMatch(TargetReport::passed);
        if (!allPassed) {
            EquivalenceReport failed = failedReport(
                    oracleFile, expectedIndexVersion, expectedQueries.size(), notReadyWorkers, targetReports);
            writeReport(outputFile, failed);
            return failed;
        }

        EquivalenceReport passed = new EquivalenceReport(
                oracleFile.toString(), expectedIndexVersion, true, FailureKind.NONE, null,
                expectedQueries.size(), notReadyWorkers, List.copyOf(targetReports));
        writeReport(outputFile, passed);
        LOGGER.info("Equivalence passed for {} queries across {} ready instance(s) and gateway on {}",
                expectedQueries.size(), readyWorkers.size(), expectedIndexVersion);
        return passed;
    }

    private TargetReport checkTarget(
            String targetName,
            String baseUrl,
            String expectedIndexVersion,
            List<OracleQueries.ExpectedQuery> expectedQueries) throws InterruptedException {
        List<QueryComparison> comparisons = new ArrayList<>();
        for (OracleQueries.ExpectedQuery expected : expectedQueries) {
            comparisons.add(compareQuery(targetName, baseUrl, expectedIndexVersion, expected));
        }
        boolean targetPassed = comparisons.stream().allMatch(QueryComparison::passed);
        return new TargetReport(targetName, baseUrl, expectedIndexVersion, targetPassed, List.copyOf(comparisons));
    }

    private QueryComparison compareQuery(
            String targetName,
            String baseUrl,
            String expectedIndexVersion,
            OracleQueries.ExpectedQuery expected) throws InterruptedException {
        List<Integer> collectedIds = new ArrayList<>();
        Integer reportedTotal = null;
        String observedVersion = null;
        String encodedQuery = URLEncoder.encode(expected.query(), StandardCharsets.UTF_8).replace("+", "%20");
        int offset = 0;

        while (true) {
            String url = baseUrl + SEARCH + "?q=" + encodedQuery + "&offset=" + offset + "&limit=" + PAGE_LIMIT;
            CheckedClient.Response response;
            try {
                response = client.getRaw(url);
            } catch (IOException transportError) {
                return new QueryComparison(
                        expected.query(), false, FailureKind.INFRASTRUCTURE_ERROR,
                        expected.total(), reportedTotal, observedVersion,
                        targetName + " transport failure at offset " + offset + ": " + transportError.getMessage());
            }
            if (response.status() != HTTP_OK) {
                return new QueryComparison(
                        expected.query(), false, FailureKind.HTTP_ERROR,
                        expected.total(), reportedTotal, response.header(INDEX_VERSION_HEADER),
                        targetName + " returned HTTP " + response.status() + " for query '" + expected.query() + "'");
            }
            try {
                Stage3HeaderChecks.assertPublicOkHeaders(response, false, targetName + " " + url);
            } catch (AssertionError headerFailure) {
                return new QueryComparison(
                        expected.query(), false, FailureKind.HTTP_ERROR,
                        expected.total(), reportedTotal, response.header(INDEX_VERSION_HEADER),
                        headerFailure.getMessage());
            }

            observedVersion = response.header(INDEX_VERSION_HEADER);
            if (!expectedIndexVersion.equals(observedVersion)) {
                return new QueryComparison(
                        expected.query(), false, FailureKind.FUNCTIONAL_MISMATCH,
                        expected.total(), reportedTotal, observedVersion,
                        targetName + " answered on index_version " + observedVersion + " instead of " + expectedIndexVersion);
            }

            JsonNode json = response.json();
            if (json == null || !json.has(TOTAL) || !json.has(RESULTS) || !json.get(RESULTS).isArray()) {
                return new QueryComparison(
                        expected.query(), false, FailureKind.HTTP_ERROR,
                        expected.total(), reportedTotal, observedVersion,
                        targetName + " returned malformed search JSON payload");
            }
            int pageTotal = json.get(TOTAL).asInt();
            if (reportedTotal == null) {
                reportedTotal = pageTotal;
            } else if (reportedTotal != pageTotal) {
                return new QueryComparison(
                        expected.query(), false, FailureKind.FUNCTIONAL_MISMATCH,
                        expected.total(), pageTotal, observedVersion,
                        targetName + " changed total between pages: " + reportedTotal + " vs " + pageTotal);
            }

            List<Integer> pageIds = SearchResults.bookIds(json.get(RESULTS));
            collectedIds.addAll(pageIds);
            if (pageIds.isEmpty() || collectedIds.size() >= reportedTotal || pageIds.size() < PAGE_LIMIT) {
                break;
            }
            offset += PAGE_LIMIT;
        }

        if (reportedTotal == null || reportedTotal != expected.total()) {
            return new QueryComparison(
                    expected.query(), false, FailureKind.FUNCTIONAL_MISMATCH,
                    expected.total(), reportedTotal, observedVersion,
                    targetName + " total mismatch for '" + expected.query()
                            + "': expected " + expected.total() + " but got " + reportedTotal);
        }
        if (!collectedIds.equals(expected.bookIds())) {
            return new QueryComparison(
                    expected.query(), false, FailureKind.FUNCTIONAL_MISMATCH,
                    expected.total(), reportedTotal, observedVersion,
                    targetName + " ordered book_ids mismatch for '" + expected.query()
                            + "': expected " + expected.bookIds().size() + " ids, got " + collectedIds.size()
                            + " (first diff at index " + firstDiffIndex(expected.bookIds(), collectedIds) + ")");
        }
        return new QueryComparison(expected.query(), true, FailureKind.NONE, expected.total(), reportedTotal, observedVersion, null);
    }

    private static EquivalenceReport failedReport(
            Path oracleFile,
            String expectedVersion,
            int queryCount,
            List<WorkerDiscovery.NotReadyWorker> notReadyWorkers,
            List<TargetReport> targetReports) {
        QueryComparison firstFailure = targetReports.stream()
                .flatMap(target -> target.queries().stream())
                .filter(comparison -> !comparison.passed())
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Expected at least one failing query comparison"));
        return new EquivalenceReport(
                oracleFile.toString(),
                expectedVersion,
                false,
                firstFailure.failureKind(),
                firstFailure.detail(),
                queryCount,
                notReadyWorkers,
                List.copyOf(targetReports));
    }

    private static int firstDiffIndex(List<Integer> expected, List<Integer> actual) {
        int limit = Math.min(expected.size(), actual.size());
        for (int index = 0; index < limit; index++) {
            if (!expected.get(index).equals(actual.get(index))) {
                return index;
            }
        }
        return limit;
    }

    private static void writeReport(Path outputFile, EquivalenceReport report) throws IOException {
        Path parent = outputFile.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(outputFile.toFile(), report);
    }
}
