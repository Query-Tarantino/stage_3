package org.ulpgc.tarantino.bench.availability;

import org.ulpgc.tarantino.bench.logs.RunNodes;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * The workers in {@code query_ready} during each second of the load, for {@code timeline.csv} (SPEC §8.4): the members
 * of the last render of the load's gateway before the second ends, on the operator machine's clock, each named by its
 * {@code worker_id}, or by {@code host:port} when the manifest does not list it. Empty before the first render and
 * without the gateway's log.
 */
final class QueryReadySeconds {

    private static final String MEMBER_SEPARATOR = ";";
    private static final String NONE = "";
    private static final Duration SECOND = Duration.ofSeconds(1);

    private final List<Members> renders;

    private QueryReadySeconds(List<Members> renders) {
        this.renders = renders;
    }

    static QueryReadySeconds of(Optional<GatewayLog> gateway, String gatewayNode, RunNodes nodes) {
        return new QueryReadySeconds(gateway.map(GatewayLog::renders).orElse(List.of()).stream()
                .map(render -> new Members(nodes.onOperator(gatewayNode, render.at()), workersOf(render, nodes)))
                .sorted(Comparator.comparing(Members::at))
                .toList());
    }

    String at(Instant second) {
        Instant end = second.plus(SECOND);
        return renders.stream()
                .filter(render -> render.at().isBefore(end))
                .reduce((earlier, later) -> later)
                .map(Members::workers)
                .orElse(NONE);
    }

    private static String workersOf(GatewayLog.RoutingRender render, RunNodes nodes) {
        return render.members().stream()
                .map(member -> nodes.workerAt(member).orElse(member))
                .sorted()
                .collect(Collectors.joining(MEMBER_SEPARATOR));
    }

    private record Members(Instant at, String workers) {
    }
}
