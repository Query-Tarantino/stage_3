package org.ulpgc.tarantino.checks;

import org.ulpgc.tarantino.common.config.ToolEnvironment;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

/**
 * Environment configuration for {@code checks} (SPEC §4.7 and §6.7): public and operational gateway URLs,
 * separate client connect and request timeouts, and optional SSH user override.
 */
public record ChecksConfig(
        String publicUrl,
        String operationalUrl,
        Duration connectTimeout,
        Duration requestTimeout,
        Optional<String> sshUser) {

    public static final String PUBLIC_URL = "TARANTINO_PUBLIC_URL";
    public static final String DEFAULT_PUBLIC_URL = "http://localhost:8080";
    public static final String OPERATIONAL_URL = "TARANTINO_OPERATIONAL_URL";
    public static final String DEFAULT_OPERATIONAL_URL = "http://localhost:8081";
    public static final String REQUEST_TIMEOUT_SECONDS = "TARANTINO_REQUEST_TIMEOUT_SECONDS";
    public static final int DEFAULT_REQUEST_TIMEOUT_SECONDS = 20;
    public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(5);
    public static final String SSH_USER = "TARANTINO_SSH_USER";

    public ChecksConfig {
        publicUrl = validateUrl(PUBLIC_URL, publicUrl);
        operationalUrl = validateUrl(OPERATIONAL_URL, operationalUrl);
        connectTimeout = requirePositive(connectTimeout, "connectTimeout");
        requestTimeout = requirePositive(requestTimeout, REQUEST_TIMEOUT_SECONDS);
        sshUser = normalizeOptionalUser(sshUser);
    }

    public static ChecksConfig fromEnvironment() {
        return from(ToolEnvironment.current());
    }

    public static ChecksConfig from(Map<String, String> environment) {
        String publicUrl = readUrl(environment, PUBLIC_URL, DEFAULT_PUBLIC_URL);
        String operationalUrl = readUrl(environment, OPERATIONAL_URL, DEFAULT_OPERATIONAL_URL);
        Duration requestTimeout = readPositiveSeconds(environment, REQUEST_TIMEOUT_SECONDS, DEFAULT_REQUEST_TIMEOUT_SECONDS);
        Optional<String> sshUser = readOptionalSshUser(environment);
        return new ChecksConfig(publicUrl, operationalUrl, DEFAULT_CONNECT_TIMEOUT, requestTimeout, sshUser);
    }

    private static String readUrl(Map<String, String> environment, String name, String defaultValue) {
        if (!environment.containsKey(name)) {
            return defaultValue;
        }
        String raw = environment.get(name);
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return validateUrl(name, raw.trim());
    }

    private static String validateUrl(String name, String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        URI uri;
        try {
            uri = URI.create(raw.trim());
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(name + " is not a valid URL: " + raw, exception);
        }
        String scheme = uri.getScheme();
        if (scheme == null || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))) {
            throw new IllegalArgumentException(name + " must use http or https scheme: " + raw);
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw new IllegalArgumentException(name + " must include a host: " + raw);
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException(name + " must not include query or fragment: " + raw);
        }
        String normalized = uri.toString();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private static Duration readPositiveSeconds(Map<String, String> environment, String name, int defaultSeconds) {
        if (!environment.containsKey(name)) {
            return Duration.ofSeconds(defaultSeconds);
        }
        String raw = environment.get(name);
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(name + " must be a positive integer, was blank");
        }
        try {
            long seconds = Long.parseLong(raw.trim());
            if (seconds <= 0) {
                throw new IllegalArgumentException(name + " must be a positive integer, was: " + raw);
            }
            return Duration.ofSeconds(seconds);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(name + " must be a positive integer, was: " + raw, exception);
        }
    }

    private static Optional<String> readOptionalSshUser(Map<String, String> environment) {
        String raw = environment.get(SSH_USER);
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        return normalizeOptionalUser(Optional.of(raw));
    }

    private static Optional<String> normalizeOptionalUser(Optional<String> raw) {
        if (raw == null || raw.isEmpty() || raw.get().isBlank()) {
            return Optional.empty();
        }
        String user = raw.get().trim();
        if (user.startsWith("-") || !user.matches("^[A-Za-z0-9._-]+$")) {
            throw new IllegalArgumentException(SSH_USER + " contains invalid characters");
        }
        return Optional.of(user);
    }

    private static Duration requirePositive(Duration duration, String name) {
        if (duration == null || duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return duration;
    }
}
