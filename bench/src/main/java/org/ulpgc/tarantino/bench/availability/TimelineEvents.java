package org.ulpgc.tarantino.bench.availability;


import org.ulpgc.tarantino.bench.logs.RunNodes;
import org.ulpgc.tarantino.bench.logs.WorkerTransition;
import org.ulpgc.tarantino.bench.fault.FaultRun;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The events of each second of {@code timeline.csv} (SPEC §8.4): the fault, the restore, each {@code role},
 * {@code leader}, {@code migration} and {@code partition-lost} line (§4.8) and each claim of held work, on the operator
 * machine's clock. An event is its line without its instant, and the events of one second are joined with {@code ; }.
 */
final class TimelineEvents {

    static final String SEPARATOR = "; ";

    private static final Pattern EVENT_LINE = Pattern.compile("(?:^|\\s)((?:role|leader|migration|partition-lost) [a-z_]+=.*?)\\s+at=(\\S+)(.*)$");
    private static final Pattern NODE = Pattern.compile("\\snode=(\\S+)");
    private static final String NODE_SEPARATOR = "+";

    private final Map<Instant, String> eventsBySecond;

    private TimelineEvents(Map<Instant, String> eventsBySecond) {
        this.eventsBySecond = eventsBySecond;
    }

    static TimelineEvents of(List<String> logLines, List<WorkerTransition> transitions, Set<String> heldBookIds, FaultRun fault,
                             RunNodes nodes) {
        String stopped = String.join(NODE_SEPARATOR, fault.stoppedNodes());
        Stream<Event> faultEvents = Stream.of(new Event(fault.failedAt(), "fault nodes=" + stopped + " kind=" + fault.failureKind()),
                new Event(fault.restoredAt(), "restore nodes=" + stopped));
        Stream<Event> logEvents = logLines.stream().map(line -> event(line, nodes)).flatMap(Optional::stream);
        Stream<Event> heldClaims = transitions.stream()
                .filter(line -> line.isClaim() && line.isBookLine() && heldBookIds.contains(line.transition().id()))
                .filter(line -> !line.at().isBefore(fault.failedAt()))
                .map(line -> new Event(line.at(), "claim book=" + line.transition().id() + " to=" + line.transition().to() + " worker=" + line.worker()));
        return new TimelineEvents(Stream.of(faultEvents, logEvents, heldClaims).flatMap(events -> events)
                .sorted(Comparator.comparing(Event::at))
                .collect(Collectors.groupingBy(event -> event.at().truncatedTo(ChronoUnit.SECONDS),
                        Collectors.mapping(Event::text, Collectors.joining(SEPARATOR)))));
    }

    String of(Instant second) {
        return eventsBySecond.getOrDefault(second, "");
    }

    private static Optional<Event> event(String logLine, RunNodes nodes) {
        Matcher event = EVENT_LINE.matcher(logLine);
        if (!event.find()) {
            return Optional.empty();
        }
        Matcher node = NODE.matcher(event.group(3));
        Instant at = Instant.parse(event.group(2));
        String writer = event.group(3).strip();
        return Optional.of(new Event(node.find() ? nodes.onOperator(node.group(1), at) : at, event.group(1) + " " + writer));
    }

    private record Event(Instant at, String text) {
    }
}
