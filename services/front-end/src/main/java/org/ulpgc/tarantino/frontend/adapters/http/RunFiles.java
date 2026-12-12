package org.ulpgc.tarantino.frontend.adapters.http;

import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * The files of a run under {@code benchmarks/runs/<run_id>/}, read only: their paths and sizes, and one of them; a run
 * or a path that is not there, or a path that leaves the run's directory, is {@code 404} (SPEC §14.4).
 */
public final class RunFiles {

    private static final String RUN_ID = "run_id";
    private static final String PATH = "path";
    private static final String RUN_ID_PATTERN = "[A-Za-z0-9._-]+";

    private final Path runs;

    public RunFiles(Path root) {
        this.runs = root.resolve("benchmarks").resolve("runs").toAbsolutePath().normalize();
    }

    void register(Javalin app, String prefix) {
        app.get(prefix + "/runs/{" + RUN_ID + "}/files", this::list);
        app.get(prefix + "/runs/{" + RUN_ID + "}/files/<" + PATH + ">", this::read);
    }

    private void list(Context context) {
        Optional<Path> run = run(context);
        if (run.isEmpty()) {
            context.status(HttpStatus.NOT_FOUND);
            return;
        }
        try (Stream<Path> walked = Files.walk(run.get())) {
            context.json(walked.filter(Files::isRegularFile).sorted()
                    .map(file -> new RunFile(run.get().relativize(file).toString().replace('\\', '/'), size(file))).toList());
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }

    private void read(Context context) throws IOException {
        Optional<Path> file = run(context).map(run -> run.resolve(context.pathParam(PATH)).normalize())
                .filter(path -> path.startsWith(runs.resolve(context.pathParam(RUN_ID)))).filter(Files::isRegularFile);
        if (file.isEmpty()) {
            context.status(HttpStatus.NOT_FOUND);
            return;
        }
        context.contentType(contentType(file.get())).result(Files.newInputStream(file.get()));
    }

    private Optional<Path> run(Context context) {
        String runId = context.pathParam(RUN_ID);
        return Optional.of(runId).filter(id -> id.matches(RUN_ID_PATTERN) && !id.equals("..") && !id.equals("."))
                .map(runs::resolve).filter(Files::isDirectory);
    }

    private static String contentType(Path file) {
        String name = file.getFileName().toString();
        if (name.endsWith(".json")) {
            return "application/json";
        }
        return List.of(".csv", ".txt", ".log").stream().anyMatch(name::endsWith) ? "text/plain; charset=utf-8" : "application/octet-stream";
    }

    private static long size(Path file) {
        try {
            return Files.size(file);
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }

    record RunFile(String path, long size) {
    }
}
