package org.ulpgc.tarantino.bench.health;

/**
 * One raw health check returned inside a Consul {@code /v1/health/service/<service>} entry, preserving both the
 * original status string and its parsed {@link HealthStatus} (SPEC §12.1).
 */
public record ConsulCheck(
        String checkId,
        String serviceId,
        String rawStatus,
        HealthStatus status,
        String output) {

    public static final String NODE_MAINTENANCE_CHECK = "_node_maintenance";
    public static final String SERVICE_MAINTENANCE_PREFIX = "_service_maintenance:";

    public ConsulCheck {
        checkId = checkId == null ? "" : checkId;
        serviceId = serviceId == null ? "" : serviceId;
        rawStatus = rawStatus == null ? "" : rawStatus;
        status = status == null ? HealthStatus.UNKNOWN : status;
        output = output == null ? "" : output;
    }

    /** Whether this check is a node-level check such as {@code serfHealth} (empty {@code ServiceID} in Consul). */
    public boolean isNodeCheck() {
        return serviceId.isEmpty();
    }

    /** Whether this check belongs to a specific service instance. */
    public boolean isServiceCheck(String targetServiceId) {
        if (serviceId.isEmpty()) {
            return false;
        }
        return targetServiceId == null || targetServiceId.isEmpty() || serviceId.equals(targetServiceId);
    }

    /**
     * Whether this check represents Consul maintenance mode, either via explicit {@code maintenance} status or Consul's
     * built-in maintenance check ids ({@code _node_maintenance} and {@code _service_maintenance:<id>}).
     */
    public boolean isMaintenance() {
        return status == HealthStatus.MAINTENANCE
                || NODE_MAINTENANCE_CHECK.equals(checkId)
                || checkId.startsWith(SERVICE_MAINTENANCE_PREFIX);
    }
}
