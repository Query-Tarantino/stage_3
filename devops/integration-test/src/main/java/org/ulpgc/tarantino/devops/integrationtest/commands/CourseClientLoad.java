package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;
import org.ulpgc.tarantino.devops.integrationtest.ports.BenchTools;
import org.ulpgc.tarantino.devops.integrationtest.ports.CourseClient;
import org.ulpgc.tarantino.devops.integrationtest.ports.GroupDeployment;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * Experiment {@code course-client} (SPEC §9), as {@code scripts/bench/course-client.sh} ran it: the course's own load
 * client against the gateway of {@code n1} at {@code W4} with the whole corpus, then {@code checks documents}.
 */
public final class CourseClientLoad implements GroupExperiment {

    public static final String NAME = "course-client";
    static final String CLIENT_JAR_SHA256 = "fed53e274468d61e478b21d6e3b56532ea9b7134b85b3fdabdb4f5ab0395155d";
    private static final String CONFIGURATION = "W4";
    private static final String CANDIDATES = "mirror";
    private static final String CLIENT_LOG = "course-client.log";
    private static final String PHASE_TIMEOUT = "TARANTINO_PHASE_TIMEOUT_SECONDS";
    private static final String DEFAULT_PHASE_TIMEOUT = "1800";

    private final Path jar;
    private final String jarSha256;
    private final CourseClient client;
    private final GroupDeployment group;
    private final BenchTools tools;
    private final Path root;

    /** Refuses a JAR that is not the course client built from the professors' source. */
    public CourseClientLoad(Path jar, CourseClient client, GroupDeployment group, BenchTools tools, Path root) {
        this(jar, CLIENT_JAR_SHA256, client, group, tools, root);
    }

    CourseClientLoad(Path jar, String expectedSha256, CourseClient client, GroupDeployment group, BenchTools tools, Path root) {
        this.jar = jar.toAbsolutePath();
        if (!Files.isReadable(this.jar)) {
            throw new IllegalArgumentException("course client JAR not found or unreadable: " + this.jar);
        }
        if (!sha256(this.jar).equals(expectedSha256)) {
            throw new IllegalArgumentException(this.jar + " is not the course client built from the professors' JDK9+ source (SHA-256 " + expectedSha256 + ")");
        }
        this.jarSha256 = expectedSha256;
        this.client = client;
        this.group = group;
        this.tools = tools;
        this.root = root;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public DeploymentChoice choice(String design) {
        return new DeploymentChoice(design, CONFIGURATION, Map.of("TARANTINO_CANDIDATES", CANDIDATES));
    }

    @Override
    public List<String> plan(String design) {
        return List.of("Expected behaviour (" + design + ", " + CONFIGURATION + "):",
                "  H1: the course load client runs its full ramp against the public gateway of n1 without modification except the address",
                "  H2: every /documents/{words} request logged by the gateways answers identically to GET /search (checks documents exits 0 and writes documents.json)",
                "  H3: client stdout is saved to " + CLIENT_LOG + " with one status line per minute; the run records the JAR SHA-256 and exact command",
                "Deploy: design " + design + " at " + CONFIGURATION + " with TARANTINO_CANDIDATES=" + CANDIDATES + ", wait until all books of "
                        + WorkloadFiles.CORPUS_SHA + " are PUBLISHED and ready",
                "Client: java -jar load-test.jar http://<address of n1>:<TARANTINO_PUBLIC_PORT> using Java from the bench image (JAR: " + jar
                        + ", SHA-256 " + jarSha256 + " required), stopped at " + CourseClient.CLIENT_SECONDS + " s: it never ends, and its ramp takes about 13 to 14 min",
                "Outputs: " + CLIENT_LOG + ", collected gateway logs, and documents.json from checks documents");
    }

    @Override
    public boolean measure(ExperimentRun run) {
        String publicUrl = group.loadGateways().getFirst();
        run.log().line("course_client_jar=" + jar);
        run.log().line("course_client_jar_sha256=" + jarSha256);
        run.log().line("course_client_command=java -jar load-test.jar " + publicUrl);
        String timeout = run.environment().getOrDefault(PHASE_TIMEOUT, DEFAULT_PHASE_TIMEOUT);
        int books = WorkloadFiles.books(root.resolve(WorkloadFiles.CORPUS_SHA));
        if (tools.bench(List.of("wait", "PUBLISHED", String.valueOf(books), timeout), run.environment(), run.log()) != 0) {
            run.fail(NAME, "corpus (" + books + " books) was not published within " + timeout + " s");
            return false;
        }
        if (tools.bench(List.of("ready", run.environment().getOrDefault("TARANTINO_OPERATIONAL_URL", ""), timeout), run.environment(), run.log()) != 0) {
            run.fail(NAME, "query instances did not become ready within " + timeout + " s");
            return false;
        }
        Path clientLog = run.directory().resolve(CLIENT_LOG);
        if (client.run(jar, publicUrl, line -> keep(run, clientLog, line)) != 0) {
            run.fail(NAME, "load-test.jar exited non-zero");
            return false;
        }
        return true;
    }

    @Override
    public boolean afterCollect(ExperimentRun run) {
        if (tools.checks(List.of("documents", run.directory().toString()), run.environment(), run.log()) != 0) {
            run.fail(NAME, "checks documents reported mismatches or failed");
            return false;
        }
        return true;
    }

    private static void keep(ExperimentRun run, Path clientLog, String line) {
        run.log().line(line);
        try {
            Files.writeString(clientLog, line + System.lineSeparator(), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException unwritable) {
            throw new UncheckedIOException(unwritable);
        }
    }

    private static String sha256(Path file) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException(missing);
        }
    }
}
