package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.ulpgc.tarantino.devops.core.adapters.SystemProcessRunner;
import org.ulpgc.tarantino.devops.core.ports.ProcessRunner;
import org.ulpgc.tarantino.devops.integrationtest.ports.CourseClient;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Runs the course client in a container of the bench image of the commit, as {@code course-client.sh} did: stopped
 * after {@value CourseClient#CLIENT_SECONDS} s, killed {@value #KILL_AFTER_SECONDS} s later if it has not stopped, and
 * removed even then (SPEC §9).
 */
public final class DockerCourseClient implements CourseClient {

    private static final String CONTAINER = "course-client";
    private static final String BENCH_IMAGE = "querytarantino/tarantino-bench:";
    private static final String JAR_IN_CONTAINER = "/course-client/load-test.jar";
    private static final int KILL_AFTER_SECONDS = 30;
    private static final Duration CLEAN_UP_TIMEOUT = Duration.ofSeconds(2L * KILL_AFTER_SECONDS);

    private final ProcessRunner processes;
    private final Supplier<String> commit;
    private final Path directory;

    public DockerCourseClient(ProcessRunner processes, Supplier<String> commit, Path directory) {
        this.processes = processes;
        this.commit = commit;
        this.directory = directory;
    }

    @Override
    public int run(Path jar, String publicUrl, Consumer<String> lines) {
        docker("rm", "--force", CONTAINER);
        try {
            int exit = processes.run(List.of("docker", "run", "--rm", "--pull", "never", "--name", CONTAINER,
                    "--mount", "type=bind,source=" + jar.toAbsolutePath() + ",target=" + JAR_IN_CONTAINER + ",readonly",
                    "--entrypoint", "java", BENCH_IMAGE + commit.get(), "-jar", JAR_IN_CONTAINER, publicUrl),
                    directory, Duration.ofSeconds(CLIENT_SECONDS), lines);
            if (exit == SystemProcessRunner.TIMED_OUT) {
                lines.accept("course-client: the client never ends, so it was stopped at " + CLIENT_SECONDS + " s, after its ramp");
                return 0;
            }
            return exit;
        } finally {
            docker("stop", "--time", String.valueOf(KILL_AFTER_SECONDS), CONTAINER);
            docker("rm", "--force", CONTAINER);
        }
    }

    @Override
    public Optional<String> missingImage() {
        String image = BENCH_IMAGE + commit.get();
        boolean present = processes.run(List.of("docker", "image", "inspect", image), directory, CLEAN_UP_TIMEOUT, ignored -> {
        }) == 0;
        return present ? Optional.empty() : Optional.of(image);
    }

    private void docker(String... arguments) {
        boolean stopping = Thread.interrupted();
        try {
            processes.run(Stream.concat(Stream.of("docker"), Stream.of(arguments)).toList(), directory, CLEAN_UP_TIMEOUT, ignored -> {
            });
        } finally {
            if (stopping) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
