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
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

/**
 * The effect of remote access in design {@code grid} (SPEC §4.8 and §9): for
 * each search phase of a grid trial of {@code design-comparison} or {@code grid-backups}, every {@code term-postings-rpc}
 * line its coordinating workers wrote for the traced requests of that phase, correlated by {@code (request_id, term)}
 * with the {@code term-postings} line of the member that ran the task. The requests of a phase are the
 * {@code request_id}s of {@code load/<trial>-<phase>.csv.gz}, and the lines come from {@code logs/<trial>/}. It writes
 * {@code tasks/<trial>-<phase>.csv} and gives, for that repetition, {@code local_task_roundtrip_us},
 * {@code remote_task_roundtrip_us} and {@code remote_task_exec_us} over the correlated pairs with {@code status=ok},
 * with their raw values for the percentiles, and {@code remote_task_share} among them. What stays out of them is
 * counted apart: {@code task_failures}, the calls with another status, and {@code task_orphans}, a call with
 * {@code status=ok} whose execution line is missing or an execution line no call matches.
 */
final class RemoteTasks {

    static final String DIRECTORY = "tasks";
    static final String HEADER = "request_id,term,status,target_owner,target_remote,owner,remote,caller_worker,caller_node,"
            + "owner_node,roundtrip_us,owner_exec_us,postings";
    static final String LOCAL_TASK_ROUNDTRIP_US = "local_task_roundtrip_us";
    static final String REMOTE_TASK_ROUNDTRIP_US = "remote_task_roundtrip_us";
    static final String REMOTE_TASK_EXEC_US = "remote_task_exec_us";
    static final String REMOTE_TASK_SHARE = "remote_task_share";
    static final String TASK_FAILURES = "task_failures";
    static final String TASK_ORPHANS = "task_orphans";

    private static final Pattern DESIGN_COMPARISON_TRIAL = Pattern.compile("design-grid-config-([A-Za-z0-9]+)-rep-[1-9]\\d*");
    private static final Pattern GRID_BACKUPS_TRIAL = Pattern.compile("backups-(\\d+)-rep-[1-9]\\d*");
    private static final Pattern LOAD_FILE = Pattern.compile("(.+-rep-[1-9]\\d*)-(.+)\\.csv\\.gz");
    private static final Pattern TASK_LINE = Pattern.compile("\\btask (name=term-postings(?:-rpc)? .*)$");
    private static final Pattern CLIENTS_PHASE = Pattern.compile("clients-(\\d+)");
    private static final String RPC = "term-postings-rpc";
    private static final String CLIENTS_FACTOR = "clients";
    private static final String PHASE_FACTOR = "phase";
    private static final String BACKUPS_FACTOR = "backups";
    private static final String LOAD = "load";
    private static final String LOGS = "logs";
    private static final String CSV = ".csv";
    private static final String COLUMN_SEPARATOR = ",";
    private static final String FIELD_SEPARATOR = " ";
    private static final String ASSIGNMENT = "=";
    private static final String NAME = "name";
    private static final String REQUEST_ID = "request_id";
    private static final String TERM = "term";
    private static final String STATUS = "status";
    private static final String OK = "ok";
    private static final String TARGET_OWNER = "target_owner";
    private static final String TARGET_REMOTE = "target_remote";
    private static final String OWNER = "owner";
    private static final String REMOTE = "remote";
    private static final String ROUNDTRIP_US = "roundtrip_us";
    private static final String TOOK_US = "took_us";
    private static final String POSTINGS = "postings";
    private static final String WORKER = "worker";
    private static final String NODE = "node";
    private static final String TRUE = "true";
    private static final String MICROSECONDS = "us";
    private static final String PERCENT = "%";
    private static final String TASKS = "tasks";
    private static final double HUNDRED = 100;

    private RemoteTasks() {
    }

    /** Writes the tasks of every grid search phase of the runs into the output run and returns their values. */
    static List<Measurement> write(List<Path> runDirectories, Path outputRun) throws IOException {
        List<Measurement> measurements = new ArrayList<>();
        for (Path run : runDirectories) {
            Experiment experiment = Experiment.ofRun(run.getFileName().toString());
            if (experiment == Experiment.DESIGN_COMPARISON || experiment == Experiment.GRID_BACKUPS) {
                measurements.addAll(writeRun(experiment, run, outputRun.resolve(DIRECTORY)));
            }
        }
        return measurements;
    }

    private static List<Measurement> writeRun(Experiment experiment, Path run, Path tasksDirectory) throws IOException {
        Path load = run.resolve(LOAD);
        if (!Files.isDirectory(load)) {
            return List.of();
        }
        List<Measurement> measurements = new ArrayList<>();
        try (Stream<Path> files = Files.list(load)) {
            for (Path file : files.sorted().toList()) {
                Matcher name = LOAD_FILE.matcher(file.getFileName().toString());
                if (name.matches()) {
                    Optional<Cell> cell = gridCell(experiment, name.group(1), name.group(2));
                    if (cell.isPresent()) {
                        measurements.addAll(writePhase(run, file, name.group(1) + "-" + name.group(2), name.group(1), cell.get(), tasksDirectory));
                    }
                }
            }
        }
        return measurements;
    }

    /** The cell of a grid trial's phase, and nothing for a trial of design {@code local}. */
    static Optional<Cell> gridCell(Experiment experiment, String trial, String phase) {
        Matcher designComparison = DESIGN_COMPARISON_TRIAL.matcher(trial);
        if (experiment == Experiment.DESIGN_COMPARISON && designComparison.matches()) {
            return Optional.of(Cell.of(experiment, Experiment.GRID, designComparison.group(1), phaseFactors(phase, Map.of())));
        }
        Matcher gridBackups = GRID_BACKUPS_TRIAL.matcher(trial);
        if (experiment == Experiment.GRID_BACKUPS && gridBackups.matches()) {
            return Optional.of(Cell.of(experiment, Experiment.GRID, Experiment.BASE_CONFIGURATION,
                    phaseFactors(phase, Map.of(BACKUPS_FACTOR, gridBackups.group(1)))));
        }
        return Optional.empty();
    }

    /**
     * The trial's other factors and the phase's: {@code clients=32} for a phase named {@code clients-32}, and
     * {@code phase=<name>} for any other.
     */
    static Map<String, String> phaseFactors(String phase, Map<String, String> trialFactors) {
        Map<String, String> factors = new HashMap<>(trialFactors);
        Matcher clients = CLIENTS_PHASE.matcher(phase);
        if (clients.matches()) {
            factors.put(CLIENTS_FACTOR, clients.group(1));
        } else {
            factors.put(PHASE_FACTOR, phase);
        }
        return factors;
    }

    private static List<Measurement> writePhase(Path run, Path loadFile, String trialPhase, String trial, Cell cell,
                                                Path tasksDirectory) throws IOException {
        Set<String> requests = requests(loadFile);
        List<Map<String, String>> lines = taskLines(run.resolve(LOGS).resolve(trial)).stream()
                .filter(line -> requests.contains(line.get(REQUEST_ID)))
                .toList();
        Map<String, Map<String, String>> executions = lines.stream()
                .filter(line -> !RPC.equals(line.get(NAME)))
                .collect(Collectors.toMap(RemoteTasks::taskKey, line -> line, (first, second) -> first));
        List<Task> tasks = lines.stream()
                .filter(line -> RPC.equals(line.get(NAME)))
                .map(call -> new Task(call, Optional.ofNullable(executions.get(taskKey(call)))))
                .toList();
        Set<String> called = tasks.stream().map(task -> taskKey(task.call())).collect(Collectors.toSet());
        long uncalledExecutions = executions.keySet().stream().filter(key -> !called.contains(key)).count();
        Files.createDirectories(tasksDirectory);
        Files.write(tasksDirectory.resolve(trialPhase + CSV),
                Stream.concat(Stream.of(HEADER), tasks.stream().map(Task::csvLine)).toList());
        return measurements(cell, tasks, uncalledExecutions);
    }

    private static List<Measurement> measurements(Cell cell, List<Task> tasks, long uncalledExecutions) {
        List<Task> completed = tasks.stream().filter(Task::ok).filter(Task::correlated).toList();
        List<Measurement> measurements = new ArrayList<>();
        latency(cell, LOCAL_TASK_ROUNDTRIP_US, completed, task -> !task.remote(), Task::roundtripMicros).ifPresent(measurements::add);
        latency(cell, REMOTE_TASK_ROUNDTRIP_US, completed, Task::remote, Task::roundtripMicros).ifPresent(measurements::add);
        latency(cell, REMOTE_TASK_EXEC_US, completed, Task::remote, Task::execMicros).ifPresent(measurements::add);
        if (!completed.isEmpty()) {
            double share = HUNDRED * completed.stream().filter(Task::remote).count() / completed.size();
            measurements.add(Measurement.ofValue(cell, REMOTE_TASK_SHARE, PERCENT, share));
        }
        if (!tasks.isEmpty() || uncalledExecutions > 0) {
            long failures = tasks.stream().filter(task -> !task.ok()).count();
            long orphans = tasks.stream().filter(Task::ok).filter(task -> !task.correlated()).count() + uncalledExecutions;
            measurements.add(Measurement.ofValue(cell, TASK_FAILURES, TASKS, failures));
            measurements.add(Measurement.ofValue(cell, TASK_ORPHANS, TASKS, orphans));
        }
        return measurements;
    }

    private static Optional<Measurement> latency(Cell cell, String metric, List<Task> completed, Predicate<Task> kind,
                                                 Function<Task, Optional<Double>> micros) {
        List<Double> values = completed.stream().filter(kind).flatMap(task -> micros.apply(task).stream()).toList();
        if (values.isEmpty()) {
            return Optional.empty();
        }
        double mean = values.stream().mapToDouble(Double::doubleValue).average().orElseThrow();
        return Optional.of(new Measurement(cell, metric, MICROSECONDS, mean, values));
    }

    /** The {@code request_id}s of the load of one phase, from the file's header. */
    static Set<String> requests(Path loadFile) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(loadFile)), StandardCharsets.UTF_8))) {
            int requestColumn = Arrays.asList(Optional.ofNullable(reader.readLine()).orElse("").split(COLUMN_SEPARATOR)).indexOf(REQUEST_ID);
            if (requestColumn < 0) {
                throw new IllegalArgumentException(loadFile + " has no " + REQUEST_ID + " column");
            }
            return reader.lines().map(line -> line.split(COLUMN_SEPARATOR, -1))
                    .filter(row -> row.length > requestColumn && !row[requestColumn].isEmpty())
                    .map(row -> row[requestColumn])
                    .collect(Collectors.toSet());
        }
    }

    /** The fields of every {@code term-postings} and {@code term-postings-rpc} line of the trial's logs. */
    static List<Map<String, String>> taskLines(Path trialLogs) throws IOException {
        if (!Files.isDirectory(trialLogs)) {
            return List.of();
        }
        try (Stream<Path> logs = Files.walk(trialLogs)) {
            List<Map<String, String>> lines = new ArrayList<>();
            for (Path log : logs.filter(Files::isRegularFile).sorted().toList()) {
                try (Stream<String> logLines = Files.lines(log)) {
                    logLines.map(TASK_LINE::matcher).filter(Matcher::find).map(line -> fields(line.group(1))).forEach(lines::add);
                }
            }
            return lines;
        }
    }

    private static Map<String, String> fields(String line) {
        Map<String, String> fields = new HashMap<>();
        Arrays.stream(line.strip().split(FIELD_SEPARATOR))
                .map(field -> field.split(ASSIGNMENT, 2))
                .filter(pair -> pair.length == 2)
                .forEach(pair -> fields.putIfAbsent(pair[0], pair[1]));
        return fields;
    }

    private static String taskKey(Map<String, String> line) {
        return line.get(REQUEST_ID) + FIELD_SEPARATOR + line.get(TERM);
    }

    /** One {@code term-postings-rpc} line and, when it completed, the {@code term-postings} line of its execution. */
    record Task(Map<String, String> call, Optional<Map<String, String>> execution) {

        boolean ok() {
            return OK.equals(call.get(STATUS));
        }

        boolean remote() {
            return TRUE.equals(call.get(REMOTE));
        }

        boolean correlated() {
            return execution.isPresent();
        }

        Optional<Double> roundtripMicros() {
            return number(call.get(ROUNDTRIP_US));
        }

        Optional<Double> execMicros() {
            return execution.flatMap(line -> number(line.get(TOOK_US)));
        }

        String csvLine() {
            return String.join(COLUMN_SEPARATOR, called(REQUEST_ID), called(TERM), called(STATUS), called(TARGET_OWNER),
                    called(TARGET_REMOTE), called(OWNER), called(REMOTE), called(WORKER), called(NODE),
                    executed(NODE), called(ROUNDTRIP_US), executed(TOOK_US), executed(POSTINGS));
        }

        private String called(String field) {
            return call.getOrDefault(field, "");
        }

        private String executed(String field) {
            return execution.map(line -> line.getOrDefault(field, "")).orElse("");
        }

        private static Optional<Double> number(String value) {
            return Optional.ofNullable(value).filter(text -> !text.isEmpty()).map(Double::parseDouble);
        }
    }
}
