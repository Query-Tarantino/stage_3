package org.ulpgc.tarantino.bench.faultload;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FaultLoadRuntimeConfigTest {

    @Test
    void usesConfirmedSpecDefaultsWhenEnvironmentVariablesAreAbsentOrBlank(@TempDir Path tempDir) {
        FaultLoadPaths paths = FaultLoadPaths.fromRepositoryRoot(tempDir);
        FaultLoadRuntimeConfig fromEmptyEnv = FaultLoadRuntimeConfig.fromEnvironment(Map.of(), paths);

        assertEquals("http://localhost:8080", fromEmptyEnv.gatewayBaseUrl());
        assertEquals(50.0, fromEmptyEnv.loadConfig().ratePerSecond());
        assertEquals(Duration.ofSeconds(2), fromEmptyEnv.loadConfig().requestTimeout());
        assertEquals(Duration.ofSeconds(2), fromEmptyEnv.loadConfig().connectTimeout());
        assertEquals(Optional.empty(), fromEmptyEnv.loadConfig().duration());
        assertEquals(FaultLoadConfig.DEFAULT_MAX_IN_FLIGHT, fromEmptyEnv.loadConfig().maxInFlight());
        assertEquals(FaultLoadConfig.SaturationPolicy.DROP, fromEmptyEnv.loadConfig().saturationPolicy());
        assertEquals(FaultLoadConfig.DEFAULT_SHUTDOWN_TIMEOUT, fromEmptyEnv.loadConfig().shutdownTimeout());

        FaultLoadRuntimeConfig fromBlankEnv = FaultLoadRuntimeConfig.fromEnvironment(
                Map.of(
                        FaultLoadRuntimeConfig.ENV_FAULT_RATE, "   ",
                        FaultLoadRuntimeConfig.ENV_REQUEST_TIMEOUT_SECONDS, "",
                        FaultLoadRuntimeConfig.ENV_PUBLIC_URL, "  "),
                paths);
        assertEquals(fromEmptyEnv, fromBlankEnv);
    }

    @Test
    void appliesEnvironmentValuesExplicitOverridesOptionalDurationAndSaturationPolicies(@TempDir Path tempDir) {
        FaultLoadPaths paths = FaultLoadPaths.fromWorkloadDirectory(tempDir.resolve("workload"));
        Map<String, String> env = Map.of(
                FaultLoadRuntimeConfig.ENV_FAULT_RATE, "75.5",
                FaultLoadRuntimeConfig.ENV_REQUEST_TIMEOUT_SECONDS, "3",
                FaultLoadRuntimeConfig.ENV_PUBLIC_URL, "http://10.0.0.11:80/");

        FaultLoadRuntimeConfig fromEnv = FaultLoadRuntimeConfig.fromEnvironment(env, paths);
        assertEquals("http://10.0.0.11:80", fromEnv.gatewayBaseUrl());
        assertEquals(75.5, fromEnv.loadConfig().ratePerSecond());
        assertEquals(Duration.ofSeconds(3), fromEnv.loadConfig().requestTimeout());
        assertEquals(Duration.ofSeconds(3), fromEnv.loadConfig().connectTimeout());

        FaultLoadRuntimeConfig boundedWait = FaultLoadRuntimeConfig.builder(paths)
                .withEnvironment(env)
                .gatewayBaseUrl("http://10.0.0.12:8080/")
                .ratePerSecond(40.0)
                .duration(Optional.of(Duration.ofSeconds(90)))
                .requestTimeout(Duration.ofMillis(1_500))
                .connectTimeout(Duration.ofMillis(750))
                .maxInFlight(64)
                .boundedWaitOnSaturation(Duration.ofMillis(200), 16)
                .shutdownTimeout(Duration.ofSeconds(4))
                .build();

        assertEquals("http://10.0.0.12:8080", boundedWait.gatewayBaseUrl());
        assertEquals(40.0, boundedWait.loadConfig().ratePerSecond());
        assertEquals(Optional.of(Duration.ofSeconds(90)), boundedWait.loadConfig().duration());
        assertEquals(Duration.ofMillis(1_500), boundedWait.loadConfig().requestTimeout());
        assertEquals(Duration.ofMillis(750), boundedWait.loadConfig().connectTimeout());
        assertEquals(64, boundedWait.loadConfig().maxInFlight());
        assertEquals(FaultLoadConfig.SaturationPolicy.BOUNDED_WAIT, boundedWait.loadConfig().saturationPolicy());
        assertEquals(Duration.ofMillis(200), boundedWait.loadConfig().maxSaturationWait());
        assertEquals(16, boundedWait.loadConfig().maxPendingWaiters());
        assertEquals(Duration.ofSeconds(4), boundedWait.loadConfig().shutdownTimeout());

        FaultLoadRuntimeConfig switchedToDrop = FaultLoadRuntimeConfig.builder(paths)
                .boundedWaitOnSaturation(Duration.ofMillis(100), 4)
                .dropOnSaturation()
                .build();
        assertEquals(FaultLoadConfig.SaturationPolicy.DROP, switchedToDrop.loadConfig().saturationPolicy());
        assertEquals(Duration.ZERO, switchedToDrop.loadConfig().maxSaturationWait());
        assertEquals(0, switchedToDrop.loadConfig().maxPendingWaiters());
    }

    @Test
    void rejectsInvalidEnvironmentAndBuilderValuesWithIdentifyingMessages(@TempDir Path tempDir) {
        FaultLoadPaths paths = FaultLoadPaths.fromRepositoryRoot(tempDir);

        IllegalArgumentException badRate = assertThrows(IllegalArgumentException.class, () ->
                FaultLoadRuntimeConfig.fromEnvironment(Map.of(FaultLoadRuntimeConfig.ENV_FAULT_RATE, "abc"), paths));
        assertTrue(badRate.getMessage().contains(FaultLoadRuntimeConfig.ENV_FAULT_RATE));

        IllegalArgumentException negativeRate = assertThrows(IllegalArgumentException.class, () ->
                FaultLoadRuntimeConfig.fromEnvironment(Map.of(FaultLoadRuntimeConfig.ENV_FAULT_RATE, "-5"), paths));
        assertTrue(negativeRate.getMessage().contains(FaultLoadRuntimeConfig.ENV_FAULT_RATE));

        IllegalArgumentException badTimeout = assertThrows(IllegalArgumentException.class, () ->
                FaultLoadRuntimeConfig.fromEnvironment(
                        Map.of(FaultLoadRuntimeConfig.ENV_REQUEST_TIMEOUT_SECONDS, "0"), paths));
        assertTrue(badTimeout.getMessage().contains(FaultLoadRuntimeConfig.ENV_REQUEST_TIMEOUT_SECONDS));

        IllegalArgumentException nonIntTimeout = assertThrows(IllegalArgumentException.class, () ->
                FaultLoadRuntimeConfig.fromEnvironment(
                        Map.of(FaultLoadRuntimeConfig.ENV_REQUEST_TIMEOUT_SECONDS, "2.5"), paths));
        assertTrue(nonIntTimeout.getMessage().contains(FaultLoadRuntimeConfig.ENV_REQUEST_TIMEOUT_SECONDS));

        IllegalArgumentException badUrl = assertThrows(IllegalArgumentException.class, () ->
                FaultLoadRuntimeConfig.fromEnvironment(
                        Map.of(FaultLoadRuntimeConfig.ENV_PUBLIC_URL, "ftp://10.0.0.11:80"), paths));
        assertTrue(badUrl.getMessage().contains(FaultLoadRuntimeConfig.ENV_PUBLIC_URL));

        assertThrows(IllegalArgumentException.class, () ->
                FaultLoadRuntimeConfig.builder(paths).duration(Optional.of(Duration.ZERO)));
        assertThrows(IllegalArgumentException.class, () ->
                FaultLoadRuntimeConfig.builder(paths).maxInFlight(0));
        assertThrows(IllegalArgumentException.class, () ->
                FaultLoadRuntimeConfig.builder(paths).boundedWaitOnSaturation(Duration.ZERO, 1));
        assertThrows(IllegalArgumentException.class, () ->
                FaultLoadRuntimeConfig.builder(paths).boundedWaitOnSaturation(Duration.ofMillis(10), 0));
    }

    @Test
    void resolvesPathsExplainsMissingProbesWithBenchOracleAndAssemblesGenerator(@TempDir Path tempDir) throws IOException {
        FaultLoadPaths paths = FaultLoadPaths.fromRepositoryRoot(tempDir);
        assertEquals(tempDir.resolve("workload").resolve("queries.txt"), paths.queriesFile());
        assertEquals(tempDir.resolve("workload").resolve("expected").resolve("probes.json"), paths.probesFile());

        Files.createDirectories(paths.queriesFile().getParent());
        Files.writeString(paths.queriesFile(), "frequent: love\nlong: old man sea\n", StandardCharsets.UTF_8);

        NoSuchFileException missingProbes = assertThrows(NoSuchFileException.class, paths::loadProbes);
        assertTrue(missingProbes.getMessage().contains("bench oracle"));
        assertFalse(Files.exists(paths.probesFile()));

        Files.createDirectories(paths.probesFile().getParent());
        Files.writeString(paths.probesFile(), """
                {
                  "queries": [
                    { "query": "whale", "total": 2, "book_ids": [1, 2] }
                  ]
                }
                """, StandardCharsets.UTF_8);

        WorkloadSelector selector = paths.loadSelector();
        assertTrue(selector.hasProbes());
        assertEquals("/documents/love", selector.select(1L).path());
        assertEquals("/documents/old+man+sea", selector.select(2L).path());
        assertEquals("/documents/whale", selector.select(5L).path());

        FaultLoadRuntimeConfig runtime = FaultLoadRuntimeConfig.fromEnvironment(Map.of(), paths);
        FaultLoadClient stubClient = (path, timeout) -> new FaultLoadClient.HttpReply(
                200, Optional.of("req"), Optional.empty(), Optional.empty(), Optional.empty());
        Clock fixedClock = Clock.fixed(Instant.parse("2026-11-21T10:00:00Z"), ZoneOffset.UTC);

        try (OpenLoopLoadGenerator generator = runtime.createGenerator(stubClient, sample -> { }, fixedClock)) {
            OpenLoopLoadGenerator.RunSummary summary = generator.stop();
            assertEquals(0L, summary.scheduledCount());
            assertEquals(0L, summary.accountedCount());
        }
    }
}
