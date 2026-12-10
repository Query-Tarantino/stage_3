package org.ulpgc.tarantino.bench.trace;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Correlates client-side {@link LoadObservation} records with nginx {@link GatewayAccessEntry} records strictly by
 * {@code request_id} (SPEC §4.8, §8.4 and §12.4).
 *
 * <p>Client requests lacking a {@code request_id} (such as timeouts or connection failures before response headers
 * arrive) remain unmatched and are never heuristically matched by time, path or latency. Exact duplicate entries with
 * the same {@code request_id} are deduplicated and recorded, whereas incompatible conflicting entries sharing a
 * {@code request_id} are flagged as ambiguous rather than resolved arbitrarily.</p>
 */
public final class RequestCorrelator {

    private static final Comparator<CorrelatedRequest> CORRELATED_ORDER = Comparator
            .comparing((CorrelatedRequest item) -> item.load().instant())
            .thenComparing(CorrelatedRequest::requestId);

    private static final Comparator<LoadObservation> LOAD_ORDER = Comparator
            .comparing(LoadObservation::instant)
            .thenComparing(obs -> obs.requestId().orElse(""))
            .thenComparing(LoadObservation::path)
            .thenComparing(LoadObservation::errorKind);

    private static final Comparator<GatewayAccessEntry> GATEWAY_ORDER = Comparator
            .comparing(GatewayAccessEntry::time)
            .thenComparing(GatewayAccessEntry::requestId)
            .thenComparing(GatewayAccessEntry::uri)
            .thenComparingInt(GatewayAccessEntry::status);

    /** Explicit retry classification derived from gateway upstream attempt lists without fabricating attempts. */
    public enum RetryStatus {
        RETRIED,
        NOT_RETRIED,
        INCONSISTENT
    }

    /** Classification of duplicate {@code request_id} occurrences. */
    public enum DuplicateKind {
        EXACT_DUPLICATE,
        INCOMPATIBLE_CONFLICT
    }

    /** One client request correlated 1:1 with its gateway access log entry. */
    public record CorrelatedRequest(
            String requestId,
            LoadObservation load,
            GatewayAccessEntry gateway,
            RetryStatus retryStatus) {

        public CorrelatedRequest {
            Objects.requireNonNull(requestId, "requestId must not be null");
            Objects.requireNonNull(load, "load must not be null");
            Objects.requireNonNull(gateway, "gateway must not be null");
            Objects.requireNonNull(retryStatus, "retryStatus must not be null");
            if (requestId.isBlank()) {
                throw new IllegalArgumentException("requestId must not be blank");
            }
        }

        /** {@code true} when nginx performed a verified, consistent upstream retry for this client request. */
        public boolean isGatewayRetried() {
            return retryStatus == RetryStatus.RETRIED;
        }

        /** {@code true} when the gateway entry had inconsistent upstream list lengths. */
        public boolean hasInconsistentUpstreamLists() {
            return retryStatus == RetryStatus.INCONSISTENT;
        }

        /** {@code true} when nginx logged HTTP 499 for this request (distinct from client timeout). */
        public boolean isClientAborted() {
            return gateway.clientAborted();
        }

        /** Final upstream endpoint attempted by nginx, if any. */
        public Optional<String> finalUpstreamAddr() {
            return gateway.finalUpstreamAddr();
        }
    }

    /** Diagnostic record for a {@code request_id} appearing more than once in load and/or gateway inputs. */
    public record DuplicateRecord(
            String requestId,
            DuplicateKind kind,
            List<LoadObservation> loadEntries,
            List<GatewayAccessEntry> gatewayEntries) {

        public DuplicateRecord {
            Objects.requireNonNull(requestId, "requestId must not be null");
            Objects.requireNonNull(kind, "kind must not be null");
            loadEntries = List.copyOf(Objects.requireNonNull(loadEntries, "loadEntries must not be null"));
            gatewayEntries = List.copyOf(Objects.requireNonNull(gatewayEntries, "gatewayEntries must not be null"));
        }

        /** {@code true} when duplicate entries with the same {@code request_id} disagree and cannot be merged. */
        public boolean isAmbiguous() {
            return kind == DuplicateKind.INCOMPATIBLE_CONFLICT;
        }
    }

    /** Immutable, deterministically ordered result of correlating client load and gateway access entries. */
    public record CorrelationResult(
            List<CorrelatedRequest> correlatedRequests,
            List<LoadObservation> unmatchedLoadObservations,
            List<GatewayAccessEntry> unmatchedGatewayEntries,
            List<DuplicateRecord> duplicateRecords) {

        public CorrelationResult {
            correlatedRequests = List.copyOf(Objects.requireNonNull(correlatedRequests, "correlatedRequests must not be null"));
            unmatchedLoadObservations = List.copyOf(
                    Objects.requireNonNull(unmatchedLoadObservations, "unmatchedLoadObservations must not be null"));
            unmatchedGatewayEntries = List.copyOf(
                    Objects.requireNonNull(unmatchedGatewayEntries, "unmatchedGatewayEntries must not be null"));
            duplicateRecords = List.copyOf(Objects.requireNonNull(duplicateRecords, "duplicateRecords must not be null"));
        }

        /** Returns all correlated client load observations. */
        public List<LoadObservation> correlatedLoads() {
            return correlatedRequests.stream().map(CorrelatedRequest::load).toList();
        }

        /** Returns all correlated gateway access entries. */
        public List<GatewayAccessEntry> correlatedGatewayEntries() {
            return correlatedRequests.stream().map(CorrelatedRequest::gateway).toList();
        }

        /** Returns correlated requests where nginx performed a consistent upstream retry (counted once per request). */
        public List<CorrelatedRequest> retriedRequests() {
            return correlatedRequests.stream().filter(CorrelatedRequest::isGatewayRetried).toList();
        }

        /** Returns correlated requests whose gateway upstream lists had inconsistent lengths. */
        public List<CorrelatedRequest> inconsistentUpstreamRequests() {
            return correlatedRequests.stream().filter(CorrelatedRequest::hasInconsistentUpstreamLists).toList();
        }

        /** Returns duplicate records representing incompatible conflicting entries for the same {@code request_id}. */
        public List<DuplicateRecord> ambiguousRecords() {
            return duplicateRecords.stream().filter(DuplicateRecord::isAmbiguous).toList();
        }

        /** {@code true} when at least one conflicting duplicate {@code request_id} was detected. */
        public boolean hasAmbiguousDuplicates() {
            return duplicateRecords.stream().anyMatch(DuplicateRecord::isAmbiguous);
        }

        /** Returns every non-ambiguous client observation (correlated plus unmatched), sorted deterministically. */
        public List<LoadObservation> allClientObservations() {
            List<LoadObservation> all = new ArrayList<>(correlatedRequests.size() + unmatchedLoadObservations.size());
            for (CorrelatedRequest item : correlatedRequests) {
                all.add(item.load());
            }
            all.addAll(unmatchedLoadObservations);
            all.sort(LOAD_ORDER);
            return List.copyOf(all);
        }

        /** Returns all failed client requests (HTTP error, timeout or connection error), counted once each. */
        public List<LoadObservation> failedClientRequests() {
            return allClientObservations().stream().filter(LoadObservation::isFailed).toList();
        }

        /** Returns all client requests that failed with a non-200 HTTP status. */
        public List<LoadObservation> httpErrorClientRequests() {
            return allClientObservations().stream().filter(LoadObservation::isHttpError).toList();
        }

        /** Returns all client requests that expired on the client timeout. */
        public List<LoadObservation> timeoutClientRequests() {
            return allClientObservations().stream().filter(LoadObservation::isTimeout).toList();
        }

        /** Returns all client requests that failed with a connection error. */
        public List<LoadObservation> connectionErrorClientRequests() {
            return allClientObservations().stream().filter(LoadObservation::isConnectionError).toList();
        }

        /**
         * Returns all non-ambiguous gateway entries where nginx logged HTTP 499 (client abort), kept strictly separate
         * from client timeout observations.
         */
        public List<GatewayAccessEntry> clientAbortedGatewayEntries() {
            List<GatewayAccessEntry> aborted = new ArrayList<>();
            for (CorrelatedRequest item : correlatedRequests) {
                if (item.isClientAborted()) {
                    aborted.add(item.gateway());
                }
            }
            for (GatewayAccessEntry entry : unmatchedGatewayEntries) {
                if (entry.clientAborted()) {
                    aborted.add(entry);
                }
            }
            aborted.sort(GATEWAY_ORDER);
            return List.copyOf(aborted);
        }
    }

    /** Correlates client {@code loadObservations} and {@code gatewayEntries} by exact {@code request_id}. */
    public CorrelationResult correlate(
            List<LoadObservation> loadObservations,
            List<GatewayAccessEntry> gatewayEntries) {
        Objects.requireNonNull(loadObservations, "loadObservations must not be null");
        Objects.requireNonNull(gatewayEntries, "gatewayEntries must not be null");

        Map<String, List<LoadObservation>> loadsById = new LinkedHashMap<>();
        List<LoadObservation> unmatchedLoads = new ArrayList<>();
        for (LoadObservation load : loadObservations) {
            Objects.requireNonNull(load, "load observation must not be null");
            if (load.requestId().isPresent()) {
                loadsById.computeIfAbsent(load.requestId().get(), key -> new ArrayList<>()).add(load);
            } else {
                unmatchedLoads.add(load);
            }
        }

        Map<String, List<GatewayAccessEntry>> gatewaysById = new LinkedHashMap<>();
        List<GatewayAccessEntry> unmatchedGateways = new ArrayList<>();
        for (GatewayAccessEntry entry : gatewayEntries) {
            Objects.requireNonNull(entry, "gateway access entry must not be null");
            if (!entry.requestId().isBlank()) {
                gatewaysById.computeIfAbsent(entry.requestId(), key -> new ArrayList<>()).add(entry);
            } else {
                unmatchedGateways.add(entry);
            }
        }

        Set<String> allIds = new TreeSet<>();
        allIds.addAll(loadsById.keySet());
        allIds.addAll(gatewaysById.keySet());

        List<CorrelatedRequest> correlated = new ArrayList<>();
        List<DuplicateRecord> duplicates = new ArrayList<>();

        for (String requestId : allIds) {
            List<LoadObservation> loads = loadsById.getOrDefault(requestId, List.of());
            List<GatewayAccessEntry> gateways = gatewaysById.getOrDefault(requestId, List.of());
            boolean hasDuplicate = loads.size() > 1 || gateways.size() > 1;

            if (!hasDuplicate) {
                if (loads.size() == 1 && gateways.size() == 1) {
                    correlated.add(toCorrelated(requestId, loads.getFirst(), gateways.getFirst()));
                } else if (loads.size() == 1) {
                    unmatchedLoads.add(loads.getFirst());
                } else if (gateways.size() == 1) {
                    unmatchedGateways.add(gateways.getFirst());
                }
                continue;
            }

            List<LoadObservation> distinctLoads = List.copyOf(new LinkedHashSet<>(loads));
            List<GatewayAccessEntry> distinctGateways = List.copyOf(new LinkedHashSet<>(gateways));
            if (distinctLoads.size() <= 1 && distinctGateways.size() <= 1) {
                duplicates.add(new DuplicateRecord(requestId, DuplicateKind.EXACT_DUPLICATE, loads, gateways));
                if (distinctLoads.size() == 1 && distinctGateways.size() == 1) {
                    correlated.add(toCorrelated(requestId, distinctLoads.getFirst(), distinctGateways.getFirst()));
                } else if (distinctLoads.size() == 1) {
                    unmatchedLoads.add(distinctLoads.getFirst());
                } else if (distinctGateways.size() == 1) {
                    unmatchedGateways.add(distinctGateways.getFirst());
                }
            } else {
                duplicates.add(new DuplicateRecord(requestId, DuplicateKind.INCOMPATIBLE_CONFLICT, loads, gateways));
            }
        }

        correlated.sort(CORRELATED_ORDER);
        unmatchedLoads.sort(LOAD_ORDER);
        unmatchedGateways.sort(GATEWAY_ORDER);

        return new CorrelationResult(correlated, unmatchedLoads, unmatchedGateways, duplicates);
    }

    /** Classifies gateway retry status without inventing attempts when upstream lists disagree. */
    public static RetryStatus retryStatusOf(GatewayAccessEntry entry) {
        Objects.requireNonNull(entry, "entry must not be null");
        if (!entry.hasConsistentUpstreamLists()) {
            return RetryStatus.INCONSISTENT;
        }
        return entry.retried() ? RetryStatus.RETRIED : RetryStatus.NOT_RETRIED;
    }

    private static CorrelatedRequest toCorrelated(
            String requestId,
            LoadObservation load,
            GatewayAccessEntry gateway) {
        return new CorrelatedRequest(requestId, load, gateway, retryStatusOf(gateway));
    }
}
