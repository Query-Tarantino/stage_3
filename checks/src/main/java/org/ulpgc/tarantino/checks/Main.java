package org.ulpgc.tarantino.checks;

import org.ulpgc.tarantino.common.config.ToolEnvironment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.terms.FileStopwordsLoader;
import org.ulpgc.tarantino.common.terms.Tokenizer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * CLI entry point for Stage 3 functional checks, {@code checks equivalence} and {@code checks documents}
 * (SPEC §4.7, §6 and §9).
 */
public class Main {

    static final int EXIT_OK = 0;
    static final int EXIT_FAILED = 1;
    static final int EXIT_USAGE = 2;
    static final int EXIT_INFRASTRUCTURE_ERROR = 3;

    private static final Logger LOGGER = LoggerFactory.getLogger(Main.class);
    private static final String GENERATE_EXPECTED = "--generate-expected";
    private static final String EQUIVALENCE = "equivalence";
    private static final String DOCUMENTS = "documents";
    private static final String OUTPUT_FLAG = "--output";
    private static final String INTERNAL_FLAG = "--internal";
    private static final String MISSING_BOOK_FLAG = "--missing-book";
    private static final String REPLICATE_TARGET_FLAG = "--replicate-target";
    private static final String OPENAPI = "api/openapi.yaml";
    private static final String STOPWORDS = "workload/stopwords.txt";
    private static final String SAMPLE_IDS = "workload/sample_ids.txt";
    private static final String EXPECTED = "checks/expected.json";
    private static final String RETRY_EVERY_METHOD = "jdk.httpclient.enableAllMethodRetry";

    /**
     * Runs the checks. A gateway reloads nginx after every render of its upstreams (SPEC §12.3), which closes the idle
     * connections the client keeps, and the JDK client resends a request that met such a connection only when it is
     * idempotent: {@code POST /ingest/{book_id}} is idempotent in effect, because the claim decides (SPEC §5.1), so every
     * method is resent once.
     */
    public static void main(String[] args) {
        System.setProperty(RETRY_EVERY_METHOD, Boolean.TRUE.toString());
        int exitCode = run(args, ToolEnvironment.current());
        if (exitCode != EXIT_OK) {
            System.exit(exitCode);
        }
    }

    /**
     * Runs the checks in a caller's JVM with that environment, giving the exit code {@link #main} exits with (SPEC §14.2).
     * The JDK reads {@code jdk.httpclient.enableAllMethodRetry} once, at the JVM's first request, so that JVM sets it when
     * it starts, as {@link #main} does.
     */
    public static int run(List<String> args, Map<String, String> environment) {
        return run(args.toArray(String[]::new), environment);
    }

    static int run(String[] args, Map<String, String> environment) {
        try {
            ChecksConfig config = ChecksConfig.from(environment);
            OpenApiValidator validator = OpenApiValidator.load(RepositoryFiles.require(OPENAPI));
            CheckedClient client = new CheckedClient(validator, config.connectTimeout(), config.requestTimeout());
            return dispatch(args, config, client);
        } catch (UsageException usage) {
            LOGGER.error("Invalid arguments: {}", usage.getMessage());
            return EXIT_USAGE;
        } catch (IllegalArgumentException configurationError) {
            LOGGER.error("Invalid configuration: {}", configurationError.getMessage());
            return EXIT_USAGE;
        } catch (Exception | AssertionError failure) {
            LOGGER.error("Checks failed: {}", failure.getMessage(), failure);
            return EXIT_FAILED;
        }
    }

    static int dispatch(String[] args, ChecksConfig config, CheckedClient client) throws IOException, InterruptedException {
        if (args == null || args.length == 0) {
            runFullChecks(config, client, false);
            return EXIT_OK;
        }
        String command = args[0];
        if (GENERATE_EXPECTED.equals(command) && args.length == 1) {
            runFullChecks(config, client, true);
            return EXIT_OK;
        }
        if (EQUIVALENCE.equals(command)) {
            return runEquivalence(args, config, client);
        }
        if (DOCUMENTS.equals(command)) {
            return runDocuments(args, config, client);
        }
        throw new UsageException("Unknown command '" + command
                + "'. Usage: checks | checks --generate-expected | checks equivalence <oracle.json> [--output <file>] | checks documents <run-dir> [--output <file>]");
    }

    private static void runFullChecks(ChecksConfig config, CheckedClient client, boolean generateExpected)
            throws IOException, InterruptedException {
        Tokenizer tokenizer = new Tokenizer(new FileStopwordsLoader(RepositoryFiles.require(STOPWORDS)).stopwords());
        Optional<NodeInventory> inventory = NodeInventory.findDefault();
        Optional<String> effectiveSshUser = config.sshUser().or(() -> inventory.flatMap(NodeInventory::sshUser));
        SshRemoteClient ssh = new SshRemoteClient(
                new ProcessRemoteExecutor(), effectiveSshUser, config.connectTimeout(), config.requestTimeout());
        InsideCompose insideCompose = new InsideCompose(client, ssh);
        ApiChecker checker = new ApiChecker(
                client, config.publicUrl(), config.operationalUrl(), tokenizer, inventory, Optional.of(insideCompose));
        List<Integer> sampleIds = sampleIds(RepositoryFiles.require(SAMPLE_IDS));
        Path expectedPath = RepositoryFiles.find(EXPECTED).orElse(Path.of(EXPECTED));
        if (generateExpected) {
            checker.generateExpected(sampleIds, expectedPath);
            LOGGER.info("Expected answers successfully generated at {}", expectedPath);
            return;
        }
        checker.checkAll(sampleIds, expectedPath);
        LOGGER.info("All checks completed successfully");
    }

    private static int runEquivalence(String[] args, ChecksConfig config, CheckedClient client)
            throws IOException, InterruptedException {
        if (args.length < 2) {
            throw new UsageException("Usage: checks equivalence <expected-queries.json> [--output <file>]");
        }
        Path oracleFile = Path.of(args[1]);
        Path outputFile = EquivalenceCommand.DEFAULT_OUTPUT;
        if (args.length == 3) {
            outputFile = Path.of(args[2]);
        } else if (args.length == 4 && OUTPUT_FLAG.equals(args[2])) {
            outputFile = Path.of(args[3]);
        } else if (args.length != 2) {
            throw new UsageException("Usage: checks equivalence <expected-queries.json> [--output <file>]");
        }
        if (!Files.isRegularFile(oracleFile)) {
            throw new UsageException("Oracle file not found: " + oracleFile);
        }
        EquivalenceCommand command = new EquivalenceCommand(client, config.publicUrl(), config.operationalUrl());
        EquivalenceCommand.EquivalenceReport report = command.run(oracleFile, outputFile);
        if (!report.passed()) {
            LOGGER.error("Equivalence failed ({}): {}", report.failureKind(), report.failureDetail());
            return exitCodeFor(report.failureKind());
        }
        return EXIT_OK;
    }

    private static int exitCodeFor(EquivalenceCommand.FailureKind failureKind) {
        return failureKind == EquivalenceCommand.FailureKind.INFRASTRUCTURE_ERROR
                ? EXIT_INFRASTRUCTURE_ERROR
                : EXIT_FAILED;
    }

    private static int runDocuments(String[] args, ChecksConfig config, CheckedClient client)
            throws IOException, InterruptedException {
        if (args.length < 2) {
            throw new UsageException("Usage: checks documents <run-dir> [--output <file>] | checks documents --internal <worker-url> <book_id> [--missing-book <id>] [--replicate-target <node>]");
        }
        if (INTERNAL_FLAG.equals(args[1])) {
            return runInternalDocuments(args, client);
        }
        Path runDir = Path.of(args[1]);
        Path outputFile = runDir.resolve(DocumentsCommand.OUTPUT_FILENAME);
        if (args.length == 4 && OUTPUT_FLAG.equals(args[2])) {
            outputFile = Path.of(args[3]);
        } else if (args.length != 2) {
            throw new UsageException("Usage: checks documents <run-dir> [--output <file>]");
        }
        if (!Files.isDirectory(runDir)) {
            throw new UsageException("Run directory not found: " + runDir);
        }
        DocumentsCommand command = new DocumentsCommand(client, config.publicUrl(), config.operationalUrl());
        DocumentsCommand.DocumentsReport report = command.run(runDir, outputFile);
        if (!report.passed()) {
            LOGGER.error("Documents check failed ({}): {}", report.failureKind(), report.failureDetail());
            return exitCodeFor(report.failureKind());
        }
        return EXIT_OK;
    }

    private static int runInternalDocuments(String[] args, CheckedClient client) throws IOException, InterruptedException {
        if (args.length < 4) {
            throw new UsageException("Usage: checks documents --internal <worker-url> <book_id> [--missing-book <id>] [--replicate-target <node>]");
        }
        String workerUrl = args[2];
        int existingBookId = parsePositiveInt(args[3], "book_id");
        int missingBookId = SampleBooks.MISSING_BOOK;
        Optional<String> replicateTarget = Optional.empty();
        for (int index = 4; index < args.length; index += 2) {
            if (index + 1 >= args.length) {
                throw new UsageException("Missing value for option " + args[index]);
            }
            if (MISSING_BOOK_FLAG.equals(args[index])) {
                missingBookId = parsePositiveInt(args[index + 1], MISSING_BOOK_FLAG);
            } else if (REPLICATE_TARGET_FLAG.equals(args[index])) {
                replicateTarget = Optional.of(args[index + 1]);
            } else {
                throw new UsageException("Unknown option: " + args[index]);
            }
        }
        new InternalDocumentChecks(client).verifyWorkerDocuments(workerUrl, existingBookId, missingBookId, replicateTarget);
        return EXIT_OK;
    }

    private static int parsePositiveInt(String raw, String label) {
        try {
            int value = Integer.parseInt(raw);
            if (value <= 0) {
                throw new UsageException(label + " must be a positive integer: " + raw);
            }
            return value;
        } catch (NumberFormatException exception) {
            throw new UsageException(label + " must be a positive integer: " + raw);
        }
    }

    private static List<Integer> sampleIds(Path sampleIdsPath) throws IOException {
        return Files.readAllLines(sampleIdsPath).stream()
                .map(String::trim)
                .filter(line -> !line.isEmpty())
                .map(Integer::parseInt)
                .toList();
    }

    static final class UsageException extends RuntimeException {
        UsageException(String message) {
            super(message);
        }
    }
}
