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
import java.util.List;

import static java.net.HttpURLConnection.HTTP_OK;
import static org.ulpgc.tarantino.checks.ApiNames.INDEX_VERSION_HEADER;
import static org.ulpgc.tarantino.checks.ApiNames.RESULTS;
import static org.ulpgc.tarantino.checks.ApiNames.SEARCH;
import static org.ulpgc.tarantino.checks.ApiNames.TOTAL;

/**
 * Implements {@code checks equivalence <expected-queries.json>} (SPEC §9): verifies that every ready query worker
 * and the gateway share the published {@code index_version} of {@code GET /index/status} and return the exact
 * {@code total} and ordered {@code book_ids} across all pages of {@code limit=100}, writing a complete
 * {@code equivalence.json} covering every target, every query and every alive non-ready worker.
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
            FailureKind failureKind,
            String detail,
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
            String detail = discovered.hasReadinessErrors()
                    ? String.join("; ", discovered.readinessErrors())
                    : "No ready query instances reported by /control/workers and /ready/query";
            EquivalenceReport report = new EquivalenceReport(
                    oracleFile.toString(), null, false, FailureKind.INFRASTRUCTURE_ERROR,
                    detail, expectedQueries.size(), notReadyWorkers, List.of());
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

        List<TargetReport> targetReports = new ArrayList<>();
        for (WorkerDiscovery.ReadyWorker readyWorker : readyWorkers) {
            targetReports.add(checkTarget(
                    readyWorker.worker().workerId(),
                    readyWorker.worker().baseUrl(),
                    readyWorker.indexVersion(),
                    publishedVersion,
                    expectedQueries));
        }
        targetReports.add(checkTarget("gateway", publicUrl, null, publishedVersion, expectedQueries));

        boolean allTargetsPassed = targetReports.stream().allMatch(TargetReport::passed);
        if (!allTargetsPassed || discovered.hasReadinessErrors()) {
            EquivalenceReport failed = failedReport(
                    oracleFile,
                    publishedVersion,
                    expectedQueries.size(),
                    notReadyWorkers,
                    targetReports,
                    discovered.readinessErrors());
            writeReport(outputFile, failed);
            return failed;
        }

        EquivalenceReport passed = new EquivalenceReport(
                oracleFile.toString(), publishedVersion, true, FailureKind.NONE, null,
                expectedQueries.size(), notReadyWorkers, List.copyOf(targetReports));
        writeReport(outputFile, passed);
        LOGGER.info("Equivalence passed for {} queries across {} ready instance(s) and gateway on {}",
                expectedQueries.size(), readyWorkers.size(), publishedVersion);
        return passed;
    }

    private TargetReport checkTarget(
            String targetName,
            String baseUrl,
            String readyIndexVersion,
            String publishedIndexVersion,
            List<OracleQueries.ExpectedQuery> expectedQueries) throws InterruptedException {
        List<QueryComparison> comparisons = new ArrayList<>(expectedQueries.size());
        for (OracleQueries.ExpectedQuery expected : expectedQueries) {
            comparisons.add(compareQuery(targetName, baseUrl, publishedIndexVersion, expected));
        }

        String reportedVersion = readyIndexVersion != null
                ? readyIndexVersion
                : firstObservedVersion(comparisons);
        boolean readyVersionMismatch = readyIndexVersion != null && !publishedIndexVersion.equals(readyIndexVersion);
        FailureKind targetFailureKind = aggregateQueryFailureKind(comparisons);
        String targetDetail = firstQueryFailureDetail(comparisons, targetFailureKind);

        if (readyVersionMismatch) {
            String versionDetail = targetName + " /ready/query index_version " + readyIndexVersion
                    + " differs from /index/status index_version " + publishedIndexVersion;
            targetFailureKind = higherPriority(FailureKind.FUNCTIONAL_MISMATCH, targetFailureKind);
            targetDetail = targetDetail == null ? versionDetail : versionDetail + "; " + targetDetail;
        }

        boolean targetPassed = targetFailureKind == FailureKind.NONE;
        return new TargetReport(
                targetName,
                baseUrl,
                reportedVersion,
                targetPassed,
                targetFailureKind,
                targetDetail,
                List.copyOf(comparisons));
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
        return new QueryComparison(
                expected.query(), true, FailureKind.NONE, expected.total(), reportedTotal, observedVersion, null);
    }

    private static EquivalenceReport failedReport(
            Path oracleFile,
            String publishedVersion,
            int queryCount,
            List<WorkerDiscovery.NotReadyWorker> notReadyWorkers,
            List<TargetReport> targetReports,
            List<String> readinessErrors) {
        FailureKind globalKind = FailureKind.NONE;
        String globalDetail = null;

        for (TargetReport target : targetReports) {
            if (target.passed()) {
                continue;
            }
            FailureKind candidate = target.failureKind();
            if (priority(candidate) > priority(globalKind)) {
                globalKind = candidate;
                globalDetail = target.detail();
            }
        }
        if (!readinessErrors.isEmpty()) {
            if (priority(FailureKind.INFRASTRUCTURE_ERROR) > priority(globalKind)) {
                globalKind = FailureKind.INFRASTRUCTURE_ERROR;
                globalDetail = String.join("; ", readinessErrors);
            }
        }
        if (globalKind == FailureKind.NONE) {
            throw new IllegalStateException("Expected at least one failing target or readiness error");
        }
        return new EquivalenceReport(
                oracleFile.toString(),
                publishedVersion,
                false,
                globalKind,
                globalDetail,
                queryCount,
                notReadyWorkers,
                List.copyOf(targetReports));
    }

    private static FailureKind aggregateQueryFailureKind(List<QueryComparison> comparisons) {
        FailureKind worst = FailureKind.NONE;
        for (QueryComparison comparison : comparisons) {
            if (!comparison.passed()) {
                worst = higherPriority(worst, comparison.failureKind());
            }
        }
        return worst;
    }

    private static String firstQueryFailureDetail(List<QueryComparison> comparisons, FailureKind targetKind) {
        if (targetKind == FailureKind.NONE) {
            return null;
        }
        for (QueryComparison comparison : comparisons) {
            if (!comparison.passed() && comparison.failureKind() == targetKind) {
                return comparison.detail();
            }
        }
        return comparisons.stream()
                .filter(comparison -> !comparison.passed())
                .map(QueryComparison::detail)
                .findFirst()
                .orElse(null);
    }

    private static String firstObservedVersion(List<QueryComparison> comparisons) {
        for (QueryComparison comparison : comparisons) {
            if (comparison.indexVersion() != null && !comparison.indexVersion().isBlank()) {
                return comparison.indexVersion();
            }
        }
        return null;
    }

    private static FailureKind higherPriority(FailureKind first, FailureKind second) {
        return priority(first) >= priority(second) ? first : second;
    }

    private static int priority(FailureKind kind) {
        return switch (kind) {
            case NONE -> 0;
            case INFRASTRUCTURE_ERROR -> 1;
            case HTTP_ERROR -> 2;
            case FUNCTIONAL_MISMATCH -> 3;
        };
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
