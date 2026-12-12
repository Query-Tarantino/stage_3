package org.ulpgc.tarantino.bench.trace;

import org.ulpgc.tarantino.common.config.ToolEnvironment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.health.ConsulHealthClient;
import org.ulpgc.tarantino.bench.health.HealthStatus;
import org.ulpgc.tarantino.bench.health.HttpConsulHealthClient;
import org.ulpgc.tarantino.bench.trace.TraceAnalyzer.AnalysisInput;
import org.ulpgc.tarantino.bench.trace.TraceAnalyzer.TraceAnalysisResult;

import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntPredicate;

/**
 * {@code bench trace} (SPEC §12.4). While {@code routing-trace.sh} runs, its steps record each case in the run's
 * {@code trace-cases.json}, every instant on the operator machine's clock:
 * <ul>
 *     <li>{@code bench trace command <run dir> <join|leave|recover|role_move> <repetition> <true|false> <worker> <host:port>}
 *     opens a case just before its command, with whether it counts;</li>
 *     <li>{@code bench trace await <run dir> <health|ready|unready|passing|critical> <timeout seconds>} waits until the
 *     instance of the last case answers {@code /health} or {@code /ready/query} with {@code 200}, and records that
 *     instant; until {@code /ready/query} no longer does; or until Consul at {@code TARANTINO_CONSUL} reports it
 *     passing, or no longer does, which is when the gateways put it in {@code query_ready} or take it out;</li>
 *     <li>{@code bench trace rejoin <run dir>} records the second command of a role move, and {@code bench trace close
 *     <run dir>} where the script ended the case, its {@code window_end_at}, which no measure uses: the analysis
 *     searches a case's events until the next case's command, since a gateway's {@code routing} line or the first
 *     routed request may come after it.</li>
 * </ul>
 * Then {@code bench trace <run dir> <local|grid>} puts the cases, the load of {@code n1}'s gateway, its {@code routing} lines,
 * {@code health.csv} and the {@code role} and {@code migration} lines of the workers on one timeline, and writes
 * {@code trace.csv}, {@code routing.csv} and its measures in {@code summary.csv}.
 */
public final class TraceTool {

    static final int DONE = 0;
    static final int FAILED = 1;
    static final int WRONG_USAGE = 2;

    private static final Logger LOGGER = LoggerFactory.getLogger(TraceTool.class);
    private static final String USAGE = "Usage: bench trace <run dir> <local|grid>"
            + " | command <run dir> <join|leave|recover|role_move> <repetition> <true|false> <worker> <host:port>"
            + " | await <run dir> <health|ready|unready|passing|critical> <timeout seconds> | rejoin <run dir> | close <run dir>";
    private static final String LOAD_GATEWAY = "n1";
    private static final String CONSUL_VARIABLE = "TARANTINO_CONSUL";
    private static final String CRITICAL = "critical";
    private static final String PASSING = "passing";
    private static final Duration CONSUL_PERIOD = Duration.ofMillis(200);
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(1);
    private static final int COMMAND_ARGUMENTS = 7;
    private static final int AWAIT_ARGUMENTS = 4;
    private static final int MARK_ARGUMENTS = 2;
    private static final int ANALYZE_ARGUMENTS = 2;
    private static final List<String> DESIGNS = List.of("local", "grid");

    private TraceTool() {
    }

    public static int run(List<String> args) {
        return run(args, Clock.systemUTC(), ToolEnvironment.current());
    }

    static int run(List<String> args, Clock clock) {
        return run(args, clock, ToolEnvironment.current());
    }

    static int run(List<String> args, Clock clock, Map<String, String> environment) {
        if (args.isEmpty()) {
            return usage();
        }
        try {
            return switch (args.getFirst()) {
                case "command" -> args.size() == COMMAND_ARGUMENTS ? command(args, clock) : usage();
                case "await" -> args.size() == AWAIT_ARGUMENTS ? await(args, clock, environment) : usage();
                case "rejoin" -> args.size() == MARK_ARGUMENTS ? mark(args, TraceCaseLog.REJOIN_COMMAND_AT, clock) : usage();
                case "close" -> args.size() == MARK_ARGUMENTS ? mark(args, TraceCaseLog.WINDOW_END_AT, clock) : usage();
                default -> args.size() == ANALYZE_ARGUMENTS ? analyze(Path.of(args.getFirst()), design(args.get(1))) : usage();
            };
        } catch (IllegalArgumentException wrongArgument) {
            LOGGER.error("{}: {}", USAGE, wrongArgument.getMessage());
            return WRONG_USAGE;
        } catch (IOException | IllegalStateException failure) {
            LOGGER.error("bench trace {} failed: {}", args.getFirst(), failure.getMessage());
            return FAILED;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return FAILED;
        }
    }

    private static int command(List<String> args, Clock clock) throws IOException {
        String kind = args.get(2);
        TraceCaseInput.CaseKind.valueOf(kind.toUpperCase(Locale.ROOT));
        int repetition = Integer.parseInt(args.get(3));
        if (repetition < 1 || !List.of("true", "false").contains(args.get(4))) {
            throw new IllegalArgumentException("the repetition counts from 1 and counted is true or false");
        }
        new TraceCaseLog(Path.of(args.get(1)), clock).command(kind, repetition, Boolean.parseBoolean(args.get(4)), args.get(5), args.get(6));
        return DONE;
    }

    private static int await(List<String> args, Clock clock, Map<String, String> environment) throws IOException, InterruptedException {
        TraceCaseLog log = new TraceCaseLog(Path.of(args.get(1)), clock);
        Duration timeout = Duration.ofSeconds(Long.parseLong(args.get(3)));
        if (args.get(2).equals(CRITICAL) || args.get(2).equals(PASSING)) {
            return awaitConsul(log.lastField(TraceCaseLog.INSTANCE).orElseThrow(() -> new IllegalStateException("no case to wait for")),
                    args.get(2).equals(PASSING), timeout, clock, environment);
        }
        String endpoint = log.lastField(TraceCaseLog.ENDPOINT).orElseThrow(() -> new IllegalStateException("no case to wait for"));
        Awaited awaited = Awaited.of(args.get(2));
        Optional<Instant> at;
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build()) {
            at = new InstanceProbe(client, clock).await(endpoint, awaited.route(), awaited.condition(), timeout);
        }
        if (at.isEmpty()) {
            LOGGER.warn("{} did not become {} within {}", endpoint, args.get(2), timeout);
            return FAILED;
        }
        if (awaited.field().isPresent()) {
            log.mark(awaited.field().get(), at.get());
        }
        return DONE;
    }

    private static int awaitConsul(String worker, boolean passing, Duration timeout, Clock clock, Map<String, String> environment)
            throws InterruptedException {
        String consul = Optional.ofNullable(environment.get(CONSUL_VARIABLE))
                .orElseThrow(() -> new IllegalStateException(CONSUL_VARIABLE + " is not set"));
        Instant deadline = clock.instant().plus(timeout);
        try (ConsulHealthClient health = new HttpConsulHealthClient(consul)) {
            while (!clock.instant().isAfter(deadline)) {
                if (passes(health, worker).filter(state -> state == passing).isPresent()) {
                    return DONE;
                }
                Thread.sleep(CONSUL_PERIOD);
            }
        }
        LOGGER.warn("Consul did not report {} {} within {}", worker, passing ? PASSING : CRITICAL, timeout);
        return FAILED;
    }

    private static Optional<Boolean> passes(ConsulHealthClient health, String worker) throws InterruptedException {
        try {
            return Optional.of(health.fetch().stream().anyMatch(instance -> instance.workerId().equals(worker)
                    && instance.aggregateStatus() == HealthStatus.PASSING));
        } catch (ConsulHealthClient.ConsulQueryException unanswered) {
            return Optional.empty();
        }
    }

    private static int mark(List<String> args, String field, Clock clock) throws IOException {
        new TraceCaseLog(Path.of(args.get(1)), clock).markNow(field);
        return DONE;
    }

    private static String design(String design) {
        if (!DESIGNS.contains(design)) {
            throw new IllegalArgumentException("the design is local or grid, not " + design);
        }
        return design;
    }

    static int analyze(Path runDirectory, String design) throws IOException {
        TraceRunLayout layout = TraceRunLayout.forRun(runDirectory);
        Optional<Path> load = layout.faultLoadCsv();
        if (load.isEmpty()) {
            LOGGER.error("{} has no load/fault-load.csv.gz: the load did not run, so there is no trace", runDirectory);
            return FAILED;
        }
        ClockAdjustment clock = ClockAdjustment.fromManifest(layout.manifestFile()).adjustment();
        GatewayLogs gateways = GatewayLogs.read(layout);
        WorkerEvents workers = WorkerEvents.read(layout);
        TraceAnalysisResult result = new TraceAnalyzer().analyze(new AnalysisInput(
                TraceCasesReader.read(layout.traceCasesFile()),
                RoutingTimeline.of(gateways.routingOf(LOAD_GATEWAY), clock),
                new RequestCorrelator().correlate(new LoadCsvReader().readFile(load.get()), gateways.accessOf(LOAD_GATEWAY)),
                HealthCsvReader.read(runDirectory),
                workers.roles(),
                workers.migrations(),
                ManifestWorkerEndpoints.read(layout.manifestFile()),
                clock,
                Optional.of(LOAD_GATEWAY)));
        result.diagnostics().forEach(diagnostic -> LOGGER.warn("Case {} {} of {}: {}", diagnostic.caseKind(),
                diagnostic.repetition(), diagnostic.instance(), diagnostic.message()));
        new TraceReport(runDirectory, design).write(result, RoutingTimeline.of(gateways.routing(), clock));
        LOGGER.info("Traced {} cases of {}: {} events and {} migrations", result.caseAnalyses().size(), runDirectory,
                result.events().size(), result.migrations().size());
        return DONE;
    }

    private static int usage() {
        LOGGER.error(USAGE);
        return WRONG_USAGE;
    }

    /** What {@code bench trace await} waits for, and the field of the case that records it. */
    private enum Awaited {
        HEALTH(InstanceProbe.HEALTH, InstanceProbe.answersOk(), Optional.of(TraceCaseLog.HEALTH_OK_AT)),
        READY(InstanceProbe.READY, InstanceProbe.answersOk(), Optional.of(TraceCaseLog.READY_OK_AT)),
        UNREADY(InstanceProbe.READY, InstanceProbe.stopsAnsweringOk(), Optional.empty());

        private final String route;
        private final IntPredicate condition;
        private final Optional<String> field;

        Awaited(String route, IntPredicate condition, Optional<String> field) {
            this.route = route;
            this.condition = condition;
            this.field = field;
        }

        static Awaited of(String name) {
            return valueOf(name.toUpperCase(Locale.ROOT));
        }

        String route() {
            return route;
        }

        IntPredicate condition() {
            return condition;
        }

        Optional<String> field() {
            return field;
        }
    }

    /** The {@code routing} lines of every gateway, each named by the node of its log, and the requests of each one. */
    private record GatewayLogs(List<GatewayRoutingEntry> routing, List<GatewayLogLine> requests) {

        static GatewayLogs read(TraceRunLayout layout) throws IOException {
            GatewayLogParser parser = new GatewayLogParser();
            List<GatewayRoutingEntry> routing = new ArrayList<>();
            List<GatewayLogLine> requests = new ArrayList<>();
            for (TraceRunLayout.GatewayLogFile file : layout.gatewayLogs()) {
                GatewayLogParser.ParseResult parsed = parser.parseFile(file.path());
                warnOfMalformed(file.path(), parsed.malformedRecords().size());
                parsed.routingEntries().stream()
                        .map(entry -> new GatewayRoutingEntry(entry.upstream(), entry.members(), entry.at(), file.node()))
                        .forEach(routing::add);
                parsed.accessEntries().stream().map(entry -> new GatewayLogLine(file.node(), entry)).forEach(requests::add);
            }
            return new GatewayLogs(List.copyOf(routing), List.copyOf(requests));
        }

        List<GatewayRoutingEntry> routingOf(String node) {
            return routing.stream().filter(entry -> entry.gateway().equals(node)).toList();
        }

        List<GatewayAccessEntry> accessOf(String node) {
            return requests.stream().filter(line -> line.node().equals(node)).map(GatewayLogLine::entry).toList();
        }
    }

    private record GatewayLogLine(String node, GatewayAccessEntry entry) {
    }

    /** The {@code role} and {@code migration} lines of every process log of the run. */
    private record WorkerEvents(List<RoleEvent> roles, List<MigrationEvent> migrations) {

        static WorkerEvents read(TraceRunLayout layout) throws IOException {
            WorkerEventParser parser = new WorkerEventParser();
            List<RoleEvent> roles = new ArrayList<>();
            List<MigrationEvent> migrations = new ArrayList<>();
            for (TraceRunLayout.WorkerLogFile file : layout.workerLogs()) {
                WorkerEventParser.ParseResult parsed = parser.parseFile(file.path());
                warnOfMalformed(file.path(), parsed.malformedRecords().size());
                roles.addAll(parsed.roleEvents());
                migrations.addAll(parsed.migrationEvents());
            }
            return new WorkerEvents(List.copyOf(roles), List.copyOf(migrations));
        }
    }

    private static void warnOfMalformed(Path file, int malformed) {
        if (malformed > 0) {
            LOGGER.warn("{} has {} malformed lines, left out of the trace", file, malformed);
        }
    }
}
