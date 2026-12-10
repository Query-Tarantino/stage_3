package org.ulpgc.tarantino.bench.faultload;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Objects;

/**
 * Explicit resource path resolver for {@code workload/queries.txt} and {@code workload/expected/probes.json}
 * (SPEC §8.4 and §9).
 *
 * <p>Resolves only explicitly provided repository or workload paths with zero recursive filesystem scanning. If
 * {@code probes.json} does not exist yet, fails explicitly instructing how to generate it with {@code bench oracle}
 * instead of fabricating an artificial or empty probe catalog.</p>
 */
public record FaultLoadPaths(Path queriesFile, Path probesFile) {

    public static final String WORKLOAD_DIRECTORY = "workload";
    public static final String QUERIES_FILE_NAME = "queries.txt";
    public static final String EXPECTED_DIRECTORY = "expected";
    public static final String PROBES_FILE_NAME = "probes.json";

    public FaultLoadPaths {
        Objects.requireNonNull(queriesFile, "queriesFile must not be null");
        Objects.requireNonNull(probesFile, "probesFile must not be null");
    }

    /** Creates explicit paths from a repository root containing {@code workload/}. */
    public static FaultLoadPaths fromRepositoryRoot(Path repositoryRoot) {
        Objects.requireNonNull(repositoryRoot, "repositoryRoot must not be null");
        return fromWorkloadDirectory(repositoryRoot.resolve(WORKLOAD_DIRECTORY));
    }

    /** Creates explicit paths from a {@code workload/} directory containing {@code queries.txt} and {@code expected/}. */
    public static FaultLoadPaths fromWorkloadDirectory(Path workloadDirectory) {
        Objects.requireNonNull(workloadDirectory, "workloadDirectory must not be null");
        return new FaultLoadPaths(
                workloadDirectory.resolve(QUERIES_FILE_NAME),
                workloadDirectory.resolve(EXPECTED_DIRECTORY).resolve(PROBES_FILE_NAME));
    }

    /** Creates explicit paths directly from the query and probe file locations. */
    public static FaultLoadPaths of(Path queriesFile, Path probesFile) {
        return new FaultLoadPaths(queriesFile, probesFile);
    }

    /** Loads and validates {@code queries.txt} once via {@link WorkloadQueryCatalog}. */
    public WorkloadQueryCatalog loadQueries() throws IOException {
        return WorkloadQueryCatalog.load(queriesFile);
    }

    /**
     * Loads and validates {@code expected/probes.json} once via {@link ProbeCatalog}, failing with an explicit
     * {@code bench oracle} diagnostic when the file has not been generated yet.
     */
    public ProbeCatalog loadProbes() throws IOException {
        if (!Files.exists(probesFile)) {
            throw new NoSuchFileException(
                    probesFile.toString(),
                    null,
                    "Probes file does not exist; generate it with 'bench oracle <cacheDir> <workloadDir> <expectedDir>' (SPEC §9)");
        }
        if (!Files.isRegularFile(probesFile)) {
            throw new IOException("Probes path is not a regular file: " + probesFile);
        }
        return ProbeCatalog.load(probesFile);
    }

    /** Loads both catalogs once and builds a deterministic 4:1 {@link WorkloadSelector}. */
    public WorkloadSelector loadSelector() throws IOException {
        WorkloadQueryCatalog queries = loadQueries();
        ProbeCatalog probes = loadProbes();
        return queries.toSelector(probes);
    }
}
