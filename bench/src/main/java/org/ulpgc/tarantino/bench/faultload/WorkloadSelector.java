package org.ulpgc.tarantino.bench.faultload;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Deterministic, stateless 4:1 workload selector for {@code bench fault-load} (SPEC §8.4).
 *
 * <p>Selects requests purely as a function of the 1-based tick {@code sequenceNumber}: every 5th tick
 * ({@code sequenceNumber % 5 == 0}) selects the next probe from {@link ProbeCatalog}, while the other 4 ticks in each
 * block of 5 select the next normal query path in circular order. Because selection depends solely on
 * {@code sequenceNumber}, it is lock-free, safe for prolonged runs and independent of HTTP response latency.</p>
 */
public final class WorkloadSelector {

    public static final int BLOCK_SIZE = 5;

    /** Classification of a scheduled request. */
    public enum RequestKind {
        NORMAL,
        PROBE
    }

    /** Immutable description of one selected request for a scheduled tick. */
    public record ScheduledRequest(RequestKind kind, String path, Optional<ExpectedProbe> probe) {

        public ScheduledRequest {
            Objects.requireNonNull(kind, "kind must not be null");
            Objects.requireNonNull(path, "path must not be null");
            Objects.requireNonNull(probe, "probe must not be null");
            if (path.isBlank() || !path.startsWith("/")) {
                throw new IllegalArgumentException("Request path must start with '/': " + path);
            }
            if (kind == RequestKind.NORMAL && probe.isPresent()) {
                throw new IllegalArgumentException("NORMAL request must not carry an ExpectedProbe");
            }
            if (kind == RequestKind.PROBE && probe.isEmpty()) {
                throw new IllegalArgumentException("PROBE request requires an ExpectedProbe");
            }
        }

        /** Creates a normal search request. */
        public static ScheduledRequest normal(String path) {
            return new ScheduledRequest(RequestKind.NORMAL, path, Optional.empty());
        }

        /** Creates a probe search request carrying its expected answer. */
        public static ScheduledRequest probe(ExpectedProbe expectedProbe) {
            Objects.requireNonNull(expectedProbe, "expectedProbe must not be null");
            return new ScheduledRequest(RequestKind.PROBE, expectedProbe.path(), Optional.of(expectedProbe));
        }

        /** {@code true} when this request is a probe. */
        public boolean isProbe() {
            return kind == RequestKind.PROBE;
        }
    }

    private final List<String> queryPaths;
    private final Optional<ProbeCatalog> probeCatalog;

    private WorkloadSelector(List<String> queryPaths, Optional<ProbeCatalog> probeCatalog) {
        this.queryPaths = queryPaths;
        this.probeCatalog = probeCatalog;
    }

    /** Creates a selector interleaving 4 normal query paths with 1 probe from {@code probeCatalog} (SPEC §8.4). */
    public static WorkloadSelector queriesAndProbes(List<String> queryPaths, ProbeCatalog probeCatalog) {
        List<String> validated = validatePaths(queryPaths);
        Objects.requireNonNull(probeCatalog, "probeCatalog must not be null");
        return new WorkloadSelector(validated, Optional.of(probeCatalog));
    }

    /** Creates a selector emitting only normal query paths in circular order. */
    public static WorkloadSelector queriesOnly(List<String> queryPaths) {
        return new WorkloadSelector(validatePaths(queryPaths), Optional.empty());
    }

    /** Deterministically selects the request for the 1-based {@code sequenceNumber}. */
    public ScheduledRequest select(long sequenceNumber) {
        if (sequenceNumber < 1L) {
            throw new IllegalArgumentException("sequenceNumber must be >= 1: " + sequenceNumber);
        }
        if (probeCatalog.isEmpty()) {
            int queryIndex = (int) Math.floorMod(sequenceNumber - 1L, queryPaths.size());
            return ScheduledRequest.normal(queryPaths.get(queryIndex));
        }
        if (sequenceNumber % BLOCK_SIZE == 0L) {
            ProbeCatalog catalog = probeCatalog.get();
            long probeOrdinal = (sequenceNumber / BLOCK_SIZE) - 1L;
            int probeIndex = (int) Math.floorMod(probeOrdinal, catalog.size());
            return ScheduledRequest.probe(catalog.get(probeIndex));
        }
        long probesBefore = (sequenceNumber - 1L) / BLOCK_SIZE;
        long queryOrdinal = (sequenceNumber - 1L) - probesBefore;
        int queryIndex = (int) Math.floorMod(queryOrdinal, queryPaths.size());
        return ScheduledRequest.normal(queryPaths.get(queryIndex));
    }

    /** {@code true} when probes are configured for 4:1 interleaving. */
    public boolean hasProbes() {
        return probeCatalog.isPresent();
    }

    private static List<String> validatePaths(List<String> queryPaths) {
        Objects.requireNonNull(queryPaths, "queryPaths must not be null");
        if (queryPaths.isEmpty()) {
            throw new IllegalArgumentException("At least one query path is required");
        }
        for (String path : queryPaths) {
            if (path == null || path.isBlank() || !path.startsWith("/")) {
                throw new IllegalArgumentException("Every query path must start with '/': " + path);
            }
        }
        return List.copyOf(queryPaths);
    }
}
