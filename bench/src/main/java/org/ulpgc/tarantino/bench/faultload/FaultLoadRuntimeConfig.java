package org.ulpgc.tarantino.bench.faultload;

import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Runtime configuration assembling {@link FaultLoadConfig}, gateway URL and {@link FaultLoadPaths} from confirmed
 * SPEC §4.7 / §8.4 environment variables, documented defaults and explicit Java overrides.
 *
 * <p>Reads only the three environment variables defined by SPEC §4.7 for fault-load:
 * {@code TARANTINO_FAULT_RATE} (default 50 req/s), {@code TARANTINO_REQUEST_TIMEOUT_SECONDS} (default 2 s in
 * open-loop fault tests) and {@code TARANTINO_PUBLIC_URL} (default {@code http://localhost:8080}). Runtime tuning
 * parameters not governed by SPEC environment variables ({@code duration}, {@code connectTimeout}, {@code maxInFlight},
 * {@code saturationPolicy}, {@code BOUNDED_WAIT} limits and {@code shutdownTimeout}) are supplied explicitly via
 * {@link Builder}.</p>
 */
public record FaultLoadRuntimeConfig(
        String gatewayBaseUrl,
        FaultLoadConfig loadConfig,
        FaultLoadPaths paths) {

    public static final String ENV_FAULT_RATE = "TARANTINO_FAULT_RATE";
    public static final String ENV_REQUEST_TIMEOUT_SECONDS = "TARANTINO_REQUEST_TIMEOUT_SECONDS";
    public static final String ENV_PUBLIC_URL = "TARANTINO_PUBLIC_URL";
    public static final String DEFAULT_PUBLIC_URL = "http://localhost:8080";

    public FaultLoadRuntimeConfig {
        gatewayBaseUrl = validateGatewayUrl(gatewayBaseUrl, "gatewayBaseUrl");
        Objects.requireNonNull(loadConfig, "loadConfig must not be null");
        Objects.requireNonNull(paths, "paths must not be null");
    }

    /** Creates a runtime configuration from {@link System#getenv()} and explicit {@link FaultLoadPaths}. */
    public static FaultLoadRuntimeConfig fromSystemEnvironment(FaultLoadPaths paths) {
        return builder(paths).withEnvironment(System.getenv()).build();
    }

    /** Creates a runtime configuration from an explicit environment map and {@link FaultLoadPaths}. */
    public static FaultLoadRuntimeConfig fromEnvironment(Map<String, String> environment, FaultLoadPaths paths) {
        return builder(paths).withEnvironment(environment).build();
    }

    /** Creates a builder initialized with SPEC §4.7 / §8.4 defaults and explicit {@link FaultLoadPaths}. */
    public static Builder builder(FaultLoadPaths paths) {
        return new Builder(paths);
    }

    /** Creates a single-attempt {@link HttpFaultLoadClient} configured with {@link #gatewayBaseUrl()} and connect timeout. */
    public HttpFaultLoadClient createClient() {
        return new HttpFaultLoadClient(gatewayBaseUrl, loadConfig.connectTimeout());
    }

    /** Loads catalogs from {@link #paths()} once and assembles an {@link OpenLoopLoadGenerator} with an explicit client. */
    public OpenLoopLoadGenerator createGenerator(
            FaultLoadClient client,
            FaultLoadSampleSink sink,
            Clock clock) throws IOException {
        Objects.requireNonNull(client, "client must not be null");
        Objects.requireNonNull(sink, "sink must not be null");
        Objects.requireNonNull(clock, "clock must not be null");
        WorkloadSelector selector = paths.loadSelector();
        return new OpenLoopLoadGenerator(loadConfig, selector, new ProbeResponseValidator(), client, sink, clock);
    }

    /** Loads catalogs from {@link #paths()} once and assembles an {@link OpenLoopLoadGenerator} backed by HTTP. */
    public OpenLoopLoadGenerator createGenerator(FaultLoadSampleSink sink, Clock clock) throws IOException {
        Objects.requireNonNull(sink, "sink must not be null");
        Objects.requireNonNull(clock, "clock must not be null");
        WorkloadSelector selector = paths.loadSelector();
        HttpFaultLoadClient client = createClient();
        return new OpenLoopLoadGenerator(loadConfig, selector, new ProbeResponseValidator(), client, sink, clock);
    }

    /** Builder cleanly separating SPEC environment variables, documented defaults and explicit Java overrides. */
    public static final class Builder {

        private final FaultLoadPaths paths;
        private String gatewayBaseUrl = DEFAULT_PUBLIC_URL;
        private double ratePerSecond = FaultLoadConfig.DEFAULT_RATE_PER_SECOND;
        private Optional<Duration> duration = Optional.empty();
        private Duration requestTimeout = FaultLoadConfig.DEFAULT_REQUEST_TIMEOUT;
        private Duration connectTimeout;
        private int maxInFlight = FaultLoadConfig.DEFAULT_MAX_IN_FLIGHT;
        private FaultLoadConfig.SaturationPolicy saturationPolicy = FaultLoadConfig.SaturationPolicy.DROP;
        private Duration maxSaturationWait = Duration.ZERO;
        private int maxPendingWaiters = 0;
        private Duration shutdownTimeout = FaultLoadConfig.DEFAULT_SHUTDOWN_TIMEOUT;

        private Builder(FaultLoadPaths paths) {
            this.paths = Objects.requireNonNull(paths, "paths must not be null");
        }

        /** Applies confirmed SPEC §4.7 environment variables when present and non-blank. */
        public Builder withEnvironment(Map<String, String> environment) {
            Objects.requireNonNull(environment, "environment must not be null");
            String rawRate = trimmedEnv(environment, ENV_FAULT_RATE);
            if (rawRate != null) {
                this.ratePerSecond = parsePositiveDouble(rawRate, ENV_FAULT_RATE);
            }
            String rawTimeout = trimmedEnv(environment, ENV_REQUEST_TIMEOUT_SECONDS);
            if (rawTimeout != null) {
                this.requestTimeout = parsePositiveSeconds(rawTimeout, ENV_REQUEST_TIMEOUT_SECONDS);
            }
            String rawUrl = trimmedEnv(environment, ENV_PUBLIC_URL);
            if (rawUrl != null) {
                this.gatewayBaseUrl = validateGatewayUrl(rawUrl, ENV_PUBLIC_URL);
            }
            return this;
        }

        /** Explicitly sets the target gateway base URL, overriding {@code TARANTINO_PUBLIC_URL}. */
        public Builder gatewayBaseUrl(String gatewayBaseUrl) {
            this.gatewayBaseUrl = validateGatewayUrl(gatewayBaseUrl, "gatewayBaseUrl");
            return this;
        }

        /** Explicitly sets the target open-loop rate in requests/s, overriding {@code TARANTINO_FAULT_RATE}. */
        public Builder ratePerSecond(double ratePerSecond) {
            if (!Double.isFinite(ratePerSecond) || ratePerSecond <= 0.0) {
                throw new IllegalArgumentException("ratePerSecond must be finite and positive: " + ratePerSecond);
            }
            this.ratePerSecond = ratePerSecond;
            return this;
        }

        /** Sets an optional fixed run duration (absent means run until stopped or cancelled). */
        public Builder duration(Optional<Duration> duration) {
            Objects.requireNonNull(duration, "duration must not be null");
            if (duration.isPresent() && (duration.get().isZero() || duration.get().isNegative())) {
                throw new IllegalArgumentException("duration must be positive when present: " + duration.get());
            }
            this.duration = duration;
            return this;
        }

        /** Explicitly sets the per-request timeout, overriding {@code TARANTINO_REQUEST_TIMEOUT_SECONDS}. */
        public Builder requestTimeout(Duration requestTimeout) {
            Objects.requireNonNull(requestTimeout, "requestTimeout must not be null");
            if (requestTimeout.isZero() || requestTimeout.isNegative()) {
                throw new IllegalArgumentException("requestTimeout must be positive: " + requestTimeout);
            }
            this.requestTimeout = requestTimeout;
            return this;
        }

        /** Explicitly sets the HTTP connect timeout (defaults to {@code requestTimeout} when unset). */
        public Builder connectTimeout(Duration connectTimeout) {
            Objects.requireNonNull(connectTimeout, "connectTimeout must not be null");
            if (connectTimeout.isZero() || connectTimeout.isNegative()) {
                throw new IllegalArgumentException("connectTimeout must be positive: " + connectTimeout);
            }
            this.connectTimeout = connectTimeout;
            return this;
        }

        /** Explicitly sets the maximum concurrent in-flight requests. */
        public Builder maxInFlight(int maxInFlight) {
            if (maxInFlight < 1) {
                throw new IllegalArgumentException("maxInFlight must be >= 1: " + maxInFlight);
            }
            this.maxInFlight = maxInFlight;
            return this;
        }

        /** Configures {@link FaultLoadConfig.SaturationPolicy#DROP}. */
        public Builder dropOnSaturation() {
            this.saturationPolicy = FaultLoadConfig.SaturationPolicy.DROP;
            this.maxSaturationWait = Duration.ZERO;
            this.maxPendingWaiters = 0;
            return this;
        }

        /** Configures {@link FaultLoadConfig.SaturationPolicy#BOUNDED_WAIT} with explicit wait and waiter bounds. */
        public Builder boundedWaitOnSaturation(Duration maxSaturationWait, int maxPendingWaiters) {
            Objects.requireNonNull(maxSaturationWait, "maxSaturationWait must not be null");
            if (maxSaturationWait.isZero() || maxSaturationWait.isNegative()) {
                throw new IllegalArgumentException("maxSaturationWait must be positive: " + maxSaturationWait);
            }
            if (maxPendingWaiters < 1) {
                throw new IllegalArgumentException("maxPendingWaiters must be >= 1: " + maxPendingWaiters);
            }
            this.saturationPolicy = FaultLoadConfig.SaturationPolicy.BOUNDED_WAIT;
            this.maxSaturationWait = maxSaturationWait;
            this.maxPendingWaiters = maxPendingWaiters;
            return this;
        }

        /** Explicitly sets the cooperative shutdown drain timeout. */
        public Builder shutdownTimeout(Duration shutdownTimeout) {
            Objects.requireNonNull(shutdownTimeout, "shutdownTimeout must not be null");
            if (shutdownTimeout.isZero() || shutdownTimeout.isNegative()) {
                throw new IllegalArgumentException("shutdownTimeout must be positive: " + shutdownTimeout);
            }
            this.shutdownTimeout = shutdownTimeout;
            return this;
        }

        /** Builds an immutable, validated {@link FaultLoadRuntimeConfig}. */
        public FaultLoadRuntimeConfig build() {
            Duration resolvedConnectTimeout = connectTimeout != null ? connectTimeout : requestTimeout;
            FaultLoadConfig loadConfig = new FaultLoadConfig(
                    ratePerSecond,
                    duration,
                    requestTimeout,
                    resolvedConnectTimeout,
                    maxInFlight,
                    saturationPolicy,
                    maxSaturationWait,
                    maxPendingWaiters,
                    shutdownTimeout);
            return new FaultLoadRuntimeConfig(gatewayBaseUrl, loadConfig, paths);
        }
    }

    private static String trimmedEnv(Map<String, String> environment, String name) {
        String raw = environment.get(name);
        if (raw == null) {
            return null;
        }
        String trimmed = raw.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static double parsePositiveDouble(String raw, String name) {
        double value;
        try {
            value = Double.parseDouble(raw);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(name + " must be a positive number, got: '" + raw + "'", e);
        }
        if (!Double.isFinite(value) || value <= 0.0) {
            throw new IllegalArgumentException(name + " must be finite and positive, got: '" + raw + "'");
        }
        return value;
    }

    private static Duration parsePositiveSeconds(String raw, String name) {
        long seconds;
        try {
            seconds = Long.parseLong(raw);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(name + " must be a positive integer number of seconds, got: '" + raw + "'", e);
        }
        if (seconds <= 0L) {
            throw new IllegalArgumentException(name + " must be > 0 seconds, got: '" + raw + "'");
        }
        return Duration.ofSeconds(seconds);
    }

    private static String validateGatewayUrl(String rawUrl, String name) {
        Objects.requireNonNull(rawUrl, name + " must not be null");
        String trimmed = rawUrl.strip();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(name + " is not a valid URI: '" + rawUrl + "'", e);
        }
        String scheme = uri.getScheme();
        if ((!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))
                || uri.getHost() == null || uri.getHost().isBlank()) {
            throw new IllegalArgumentException(
                    name + " must be an absolute http/https URL with host, got: '" + rawUrl + "'");
        }
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }
}
