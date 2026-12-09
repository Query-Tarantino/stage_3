package org.ulpgc.tarantino.bench.health;

import java.util.Collection;
import java.util.Locale;

/**
 * Health state reported by Consul checks for a service instance (SPEC §12.1 and §12.4).
 *
 * <p>Precedence assumption encapsulated in {@link #aggregate(Collection)}: any non-maintenance {@link #CRITICAL}
 * check yields {@link #CRITICAL}; otherwise {@link #MAINTENANCE} overrides {@link #WARNING}; any {@link #UNKNOWN}
 * check prevents {@link #PASSING}; and an empty check list is {@link #UNKNOWN}. Raw checks are preserved on
 * {@link ServiceHealth} so downstream consumers or future contract adjustments never lose detail.
 */
public enum HealthStatus {

    PASSING,
    WARNING,
    CRITICAL,
    MAINTENANCE,
    UNKNOWN;

    /** Lowercase canonical representation matching Consul's status strings. */
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Parses a Consul status string; null, blank or unrecognized values map safely to {@link #UNKNOWN}. */
    public static HealthStatus parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return UNKNOWN;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "passing" -> PASSING;
            case "warning" -> WARNING;
            case "critical" -> CRITICAL;
            case "maintenance" -> MAINTENANCE;
            default -> UNKNOWN;
        };
    }

    /** Aggregates check states conservatively so incomplete or unknown checks never count as {@link #PASSING}. */
    public static HealthStatus aggregate(Collection<ConsulCheck> checks) {
        if (checks == null || checks.isEmpty()) {
            return UNKNOWN;
        }
        boolean hasCritical = false;
        boolean hasMaintenance = false;
        boolean hasWarning = false;
        boolean hasUnknown = false;
        for (ConsulCheck check : checks) {
            if (check == null) {
                hasUnknown = true;
                continue;
            }
            if (check.isMaintenance()) {
                hasMaintenance = true;
                continue;
            }
            switch (check.status()) {
                case CRITICAL -> hasCritical = true;
                case MAINTENANCE -> hasMaintenance = true;
                case WARNING -> hasWarning = true;
                case UNKNOWN -> hasUnknown = true;
                case PASSING -> { }
            }
        }
        if (hasCritical) {
            return CRITICAL;
        }
        if (hasMaintenance) {
            return MAINTENANCE;
        }
        if (hasWarning) {
            return WARNING;
        }
        if (hasUnknown) {
            return UNKNOWN;
        }
        return PASSING;
    }
}
