package org.ulpgc.tarantino.bench.comparison;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

/**
 * The effect of remote access in design {@code grid} (SPEC §9): for each search phase of a {@code design-comparison}
 * trial, the {@code task name=term-postings} lines of its traced requests, read from {@code logs/<trial>/}, joined with
 * the worker that received each request in {@code load/<trial>-<phase>.csv.gz}. It writes them to
 * {@code tasks/<trial>-<phase>.csv} and gives, as that repetition's values, {@code remote_task_us}, the mean time a
 * task took on its member, and {@code remote_task_share}, the percentage of tasks that ran on another worker.
 */
final class RemoteTasks {

    static final String DIRECTORY = "tasks";
    static final String HEADER = "request_id,term,worker,received,took_us";
    static final String REMOTE_TASK_US = "remote_task_us";
    static final String REMOTE_TASK_SHARE = "remote_task_share";

    private static final Pattern LOAD_FILE = Pattern.compile(
            "(design-grid-config-([A-Za-z0-9]+)-rep-[1-9]\\d*)-(.+)\\.csv\\.gz");
    private static final Pattern TASK_LINE = Pattern.compile("\\btask name=term-postings (.*)$");
    private static final Pattern CLIENTS_PHASE = Pattern.compile("clients-(\\d+)");
    private static final String LOAD = "load";
    private static final String LOGS = "logs";
    private static final String REQUEST_ID = "request_id";
    private static final String WORKER = "worker";
    private static final String TERM = "term";
    private static final String TOOK_US = "took_us";
    private static final String MICROSECONDS = "us";
    private static final String PERCENT = "%";
    private static final double HUNDRED = 100;

    private RemoteTasks() {
    }

    /** Writes the tasks of every grid search phase of the runs into the output run and returns their two values. */
    static List<Measurement> write(List<Path> runDirectories, Path outputRun) throws IOException {
        List<Measurement> measurements = new ArrayList<>();
        for (Path run : runDirectories) {
            if (Experiment.ofRun(run.getFileName().toString()) == Experiment.DESIGN_COMPARISON) {
                measurements.addAll(writeRun(run, outputRun.resolve(DIRECTORY)));
            }
        }
        return measurements;
    }

    private static List<Measurement> writeRun(Path run, Path tasksDirectory) throws IOException {
        Path load = run.resolve(LOAD);
        if (!Files.isDirectory(load)) {
            return List.of();
        }
        List<Measurement> measurements = new ArrayList<>();
        try (Stream<Path> files = Files.list(load)) {
            for (Path file : files.sorted().toList()) {
                Matcher name = LOAD_FILE.matcher(file.getFileName().toString());
                if (name.matches()) {
                    measurements.addAll(writePhase(run, file, name, tasksDirectory));
                }
            }
        }
        return measurements;
    }

    private static List<Measurement> writePhase(Path run, Path loadFile, Matcher name, Path tasksDirectory) throws IOException {
        String trial = name.group(1);
        Map<String, String> receivedBy = receivers(loadFile);
        List<Task> tasks = tasks(run.resolve(LOGS).resolve(trial)).stream()
                .filter(task -> receivedBy.containsKey(task.requestId()))
                .toList();
        Files.createDirectories(tasksDirectory);
        Files.write(tasksDirectory.resolve(trial + "-" + name.group(3) + ".csv"), Stream.concat(Stream.of(HEADER),
                tasks.stream().map(task -> task.csvLine(receivedBy.get(task.requestId())))).toList());
        if (tasks.isEmpty()) {
            return List.of();
        }
        Cell cell = new Cell(Experiment.DESIGN_COMPARISON, ComparisonTables.GRID, name.group(2) + "," + phaseFactor(name.group(3)));
        double meanMicros = tasks.stream().mapToLong(Task::tookMicros).average().orElseThrow();
        double remoteShare = HUNDRED * tasks.stream().filter(task -> !task.worker().equals(receivedBy.get(task.requestId()))).count()
                / tasks.size();
        return List.of(new Measurement(cell, REMOTE_TASK_US, MICROSECONDS, meanMicros),
                new Measurement(cell, REMOTE_TASK_SHARE, PERCENT, remoteShare));
    }

    /** {@code clients=32} for a phase named {@code clients-32}, and {@code phase=<name>} for any other. */
    static String phaseFactor(String phase) {
        Matcher clients = CLIENTS_PHASE.matcher(phase);
        return clients.matches() ? "clients=" + clients.group(1) : "phase=" + phase;
    }

    /** The worker that answered each request of the load, by its {@code request_id}, from the file's header. */
    static Map<String, String> receivers(Path loadFile) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(loadFile)), StandardCharsets.UTF_8))) {
            List<String> header = Arrays.asList(Optional.ofNullable(reader.readLine()).orElse("").split(","));
            int requestColumn = header.indexOf(REQUEST_ID);
            int workerColumn = header.indexOf(WORKER);
            if (requestColumn < 0 || workerColumn < 0) {
                throw new IllegalArgumentException(loadFile + " has no request_id and worker columns");
            }
            Map<String, String> receivers = new HashMap<>();
            reader.lines().map(line -> line.split(",", -1))
                    .filter(row -> row.length > Math.max(requestColumn, workerColumn))
                    .filter(row -> !row[requestColumn].isEmpty() && !row[workerColumn].isEmpty())
                    .forEach(row -> receivers.put(row[requestColumn], row[workerColumn]));
            return receivers;
        }
    }

    /** Every {@code task name=term-postings} line of the trial's logs, on whichever node wrote it. */
    static List<Task> tasks(Path trialLogs) throws IOException {
        if (!Files.isDirectory(trialLogs)) {
            return List.of();
        }
        try (Stream<Path> logs = Files.walk(trialLogs)) {
            List<Task> tasks = new ArrayList<>();
            for (Path log : logs.filter(Files::isRegularFile).sorted().toList()) {
                try (Stream<String> lines = Files.lines(log)) {
                    lines.map(TASK_LINE::matcher).filter(Matcher::find).map(line -> Task.of(line.group(1))).forEach(tasks::add);
                }
            }
            return tasks;
        }
    }

    record Task(String requestId, String term, String worker, long tookMicros) {

        static Task of(String fields) {
            Map<String, String> values = Arrays.stream(fields.strip().split(" "))
                    .map(field -> field.split("=", 2))
                    .filter(pair -> pair.length == 2)
                    .collect(Collectors.toMap(pair -> pair[0], pair -> pair[1], (first, second) -> first));
            return new Task(values.get(REQUEST_ID), values.get(TERM), values.get(WORKER), Long.parseLong(values.get(TOOK_US)));
        }

        String csvLine(String receiver) {
            return String.join(",", requestId, term, worker, String.valueOf(worker.equals(receiver)), String.valueOf(tookMicros));
        }
    }
}
