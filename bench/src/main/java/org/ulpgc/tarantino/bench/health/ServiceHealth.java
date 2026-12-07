package org.ulpgc.tarantino.bench.health;

import java.util.Comparator;
import java.util.List;

/**
 * Immutable observation of one service instance returned by Consul's health API (SPEC §12.1 and §12.4). Preserves
 * aggregate, service-level and node-level states together with all original {@link ConsulCheck} entries.
 */
public record ServiceHealth(
        String workerId,
        String node,
        String design,
        String address,
        int port,
        String serviceId,
        HealthStatus aggregateStatus,
        HealthStatus serviceCheckStatus,
        HealthStatus nodeCheckStatus,
        List<ConsulCheck> checks) {

    /** Deterministic ordering by {@code worker_id} and {@code service_id}, independent of Consul response order. */
    public static final Comparator<ServiceHealth> ORDER = Comparator
            .comparing(ServiceHealth::workerId)
            .thenComparing(ServiceHealth::serviceId)
            .thenComparing(ServiceHealth::address)
            .thenComparingInt(ServiceHealth::port);

    public ServiceHealth {
        workerId = workerId == null ? "" : workerId;
        node = node == null ? "" : node;
        design = design == null ? "" : design;
        address = address == null ? "" : address;
        serviceId = serviceId == null ? "" : serviceId;
        aggregateStatus = aggregateStatus == null ? HealthStatus.UNKNOWN : aggregateStatus;
        serviceCheckStatus = serviceCheckStatus == null ? HealthStatus.UNKNOWN : serviceCheckStatus;
        nodeCheckStatus = nodeCheckStatus == null ? HealthStatus.UNKNOWN : nodeCheckStatus;
        checks = checks == null ? List.of() : List.copyOf(checks);
    }
}
