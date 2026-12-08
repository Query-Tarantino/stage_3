package org.ulpgc.tarantino.bench.availability;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.availability.PeriodFigures.Figure;
import org.ulpgc.tarantino.bench.fault.FaultLoadFile;
import org.ulpgc.tarantino.bench.fault.FaultRun;
import org.ulpgc.tarantino.bench.fault.LoadRequest;
import org.ulpgc.tarantino.bench.held.HeldWork;
import org.ulpgc.tarantino.bench.stats.SummaryStats;
import org.ulpgc.tarantino.bench.logs.RunNodes;
import org.ulpgc.tarantino.bench.logs.NodeLogs;
import org.ulpgc.tarantino.bench.logs.WorkerTransition;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * {@code bench availability <run dir>} (SPEC §8.4, step 8): the availability of a fault run from its {@code fault.json}
 * and {@code load/fault-load.csv.gz}, per period into {@code summary.csv} and per second into {@code timeline.csv}, with
 * the recovery time and the first answer of a restored worker, and from the log of the gateway of {@code n1}, which the
 * load goes through, its retries and the instant its routing left out every worker of the stopped nodes; and from the
 * transition lines of {@code logs/} and {@code held.json}, the takeover of held work, the return of the restored
 * workers to it and the stale answers; and from {@code health.csv}, the Consul state of each instance in each second.
 * It refuses a run without the compressed load, which only a load that stopped cleanly writes.
 */
public final class AvailabilityTool {

    static final String TIMELINE = "timeline.csv";
    static final String RECOVERY_SECONDS = "recovery_seconds";
    static final String REJOIN_SEARCH_SECONDS = "rejoin_search_seconds";
    static final String GATEWAY_RETRIES = "gateway_retries";
    static final String DETECTION_SECONDS = "detection_seconds";
    static final String STALE_RESPONSES = "stale_responses";
    static final String LOAD_GATEWAY = "n1";
    static final String READY_MAX_LAG_VARIABLE = "TARANTINO_READY_MAX_LAG_SECONDS";
    static final Duration DEFAULT_READY_MAX_LAG = Duration.ofSeconds(10);

    private static final Logger LOGGER = LoggerFactory.getLogger(AvailabilityTool.class);
    private static final int DONE = 0;
    private static final int REFUSED = 1;
    private static final int WRONG_USAGE = 2;
    private static final String TIMELINE_HEADER = "second,period,requests_ok,requests_failed,requests_timeout,requests_saturated,incorrect_responses,gateway_retries,stale_responses,query_ready,consul_health,events";
    private static final String SEPARATOR = ",";
    private static final String LINE_END = "\n";
    private static final double MILLISECONDS_PER_SECOND = 1000;

    private AvailabilityTool() {
    }

    public static int run(List<String> args) {
        if (args.size() != 1) {
            LOGGER.error("Usage: bench availability <run dir>");
            return WRONG_USAGE;
        }
        Path runDirectory = Path.of(args.getFirst());
        FaultRun fault = FaultRun.read(runDirectory);
        if (fault.failedAt() == null || fault.restoredAt() == null) {
            LOGGER.error("{} has no failed_at or restored_at in {}", runDirectory, FaultRun.FILE_NAME);
            return REFUSED;
        }
        if (!FaultLoadFile.existsIn(runDirectory)) {
            LOGGER.error("{} has no {}: the load did not stop cleanly and the run does not count", runDirectory, FaultLoadFile.FILE);
            return REFUSED;
        }
        List<LoadRequest> requests = FaultLoadFile.read(runDirectory);
        String configuration = "scenario=" + fault.scenario() + ",design=" + fault.design();
        Path summary = runDirectory.resolve(SummaryStats.FILE_NAME);
        Arrays.stream(Period.values()).forEach(period -> new PeriodFigures(inPeriod(requests, period, fault)).figures()
                .forEach((metric, figure) -> append(summary, metric, configuration + ",period=" + period.value(), figure)));
        recoverySeconds(fault).ifPresentOrElse(seconds -> append(summary, RECOVERY_SECONDS, configuration, new Figure(seconds, PeriodFigures.SECONDS)),
                () -> LOGGER.warn("{} never reached its recovery condition: no {}", runDirectory, RECOVERY_SECONDS));
        rejoinSearchSeconds(requests, fault).ifPresentOrElse(seconds -> append(summary, REJOIN_SEARCH_SECONDS, configuration, new Figure(seconds, PeriodFigures.SECONDS)),
                () -> LOGGER.warn("No worker of {} answered the load after the restore: no {}", fault.stoppedNodes(), REJOIN_SEARCH_SECONDS));
        RunNodes nodes = RunNodes.of(runDirectory);
        List<String> logLines = NodeLogs.lines(runDirectory);
        List<WorkerTransition> transitions = WorkerTransition.of(logLines, nodes);
        Optional<HeldWork> held = HeldWork.readFrom(runDirectory);
        new WorkFigures(transitions, fault).of(held)
                .forEach((metric, figure) -> append(summary, metric, configuration, figure));
        StaleResponses stale = new StaleResponses(transitions, readyMaxLag(nodes));
        Arrays.stream(Period.values()).forEach(period -> append(summary, STALE_RESPONSES, configuration + ",period=" + period.value(),
                new Figure(inPeriod(requests, period, fault).stream().filter(stale).count(), PeriodFigures.REQUESTS)));
        Optional<GatewayLog> gateway = GatewayLog.read(runDirectory, LOAD_GATEWAY);
        gateway.ifPresentOrElse(log -> appendGatewayFigures(summary, configuration, requests, fault, log, nodes),
                () -> LOGGER.warn("{} has no log of the gateway of {}: no {} and no {}", runDirectory, LOAD_GATEWAY, GATEWAY_RETRIES, DETECTION_SECONDS));
        Predicate<LoadRequest> retried = request -> gateway.map(log -> log.retried(request.requestId())).orElse(false);
        TimelineEvents events = TimelineEvents.of(logLines, transitions, held.map(WorkFigures::heldBookIds).orElse(Set.of()), fault, nodes);
        QueryReadySeconds queryReady = QueryReadySeconds.of(gateway, LOAD_GATEWAY, nodes);
        ConsulHealthSeconds consulHealth = ConsulHealthSeconds.read(runDirectory);
        if (consulHealth.isEmpty()) {
            LOGGER.warn("{} has no poll in {}: the Consul state of every second stays empty", runDirectory, ConsulHealthSeconds.FILE);
        }
        writeTimeline(runDirectory.resolve(TIMELINE), LoadSecond.of(requests), fault, retried, stale,
                new SecondColumns(queryReady, consulHealth, events));
        LOGGER.info("Wrote the availability of {} requests of {} into {} and {}", requests.size(), runDirectory, SummaryStats.FILE_NAME, TIMELINE);
        return DONE;
    }

    private static void appendGatewayFigures(Path summary, String configuration, List<LoadRequest> requests, FaultRun fault,
                                             GatewayLog gateway, RunNodes nodes) {
        Arrays.stream(Period.values()).forEach(period -> append(summary, GATEWAY_RETRIES, configuration + ",period=" + period.value(),
                new Figure(inPeriod(requests, period, fault).stream().filter(request -> gateway.retried(request.requestId())).count(),
                        PeriodFigures.REQUESTS)));
        Set<String> stoppedAddresses = fault.stoppedNodes().stream().map(nodes::address).flatMap(Optional::stream).collect(Collectors.toSet());
        gateway.renders().stream()
                .filter(render -> render.withoutAnyOf(stoppedAddresses))
                .map(render -> nodes.onOperator(LOAD_GATEWAY, render.at()))
                .filter(at -> !at.isBefore(fault.failedAt()))
                .findFirst()
                .ifPresentOrElse(at -> append(summary, DETECTION_SECONDS, configuration, new Figure(seconds(fault.failedAt(), at), PeriodFigures.SECONDS)),
                        () -> LOGGER.warn("The gateway of {} never routed without {} after the fault: no {}", LOAD_GATEWAY, fault.stoppedNodes(), DETECTION_SECONDS));
    }

    private static double seconds(Instant from, Instant to) {
        return Duration.between(from, to).toMillis() / MILLISECONDS_PER_SECOND;
    }

    private static List<LoadRequest> inPeriod(List<LoadRequest> requests, Period period, FaultRun fault) {
        return requests.stream().filter(request -> Period.of(request.scheduledAt(), fault) == period).toList();
    }

    private static Optional<Double> recoverySeconds(FaultRun fault) {
        return Optional.ofNullable(fault.recoveredAt())
                .map(recoveredAt -> Duration.between(fault.failedAt(), recoveredAt).toMillis() / MILLISECONDS_PER_SECOND);
    }

    private static Optional<Double> rejoinSearchSeconds(List<LoadRequest> requests, FaultRun fault) {
        return requests.stream()
                .filter(request -> request.answered() && fault.stoppedNodes().contains(request.node()))
                .map(LoadRequest::scheduledAt)
                .filter(scheduledAt -> !scheduledAt.isBefore(fault.restoredAt()))
                .findFirst()
                .map(firstAnswer -> Duration.between(fault.restoredAt(), firstAnswer).toMillis() / MILLISECONDS_PER_SECOND);
    }

    private static void append(Path summary, String metric, String configuration, Figure figure) {
        try {
            SummaryStats.appendToSummary(summary, metric, configuration, SummaryStats.calculate(List.of(figure.value())), figure.unit());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Duration readyMaxLag(RunNodes nodes) {
        return nodes.processVariable(READY_MAX_LAG_VARIABLE).map(Long::parseLong).map(Duration::ofSeconds).orElseGet(() -> {
            LOGGER.warn("No process of the run sets {}: stale answers are judged with its default, {}", READY_MAX_LAG_VARIABLE, DEFAULT_READY_MAX_LAG);
            return DEFAULT_READY_MAX_LAG;
        });
    }

    private static void writeTimeline(Path file, List<LoadSecond> seconds, FaultRun fault, Predicate<LoadRequest> retried,
                                      Predicate<LoadRequest> stale, SecondColumns columns) {
        Stream<String> rows = seconds.stream().map(second -> Stream.of(second.second().toString(),
                        Period.of(second.second(), fault).value(),
                        String.valueOf(second.count(LoadRequest::answered)),
                        String.valueOf(second.count(LoadRequest::failed)),
                        String.valueOf(second.count(LoadRequest::timedOut)),
                        String.valueOf(second.count(request -> !request.sent())),
                        String.valueOf(second.count(LoadRequest::incorrect)),
                        String.valueOf(second.count(retried)),
                        String.valueOf(second.count(stale)),
                        columns.queryReady().at(second.second()),
                        columns.consulHealth().at(second.second()),
                        columns.events().of(second.second()))
                .collect(Collectors.joining(SEPARATOR)));
        try {
            Files.writeString(file, Stream.concat(Stream.of(TIMELINE_HEADER), rows).map(row -> row + LINE_END).collect(Collectors.joining()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private record SecondColumns(QueryReadySeconds queryReady, ConsulHealthSeconds consulHealth, TimelineEvents events) {
    }
}
