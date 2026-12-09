package org.ulpgc.tarantino.bench.availability;

import org.ulpgc.tarantino.bench.fault.LoadRequest;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * The requests the open loop planned in one second of the load (SPEC §8.4). A second is unavailable when at least one
 * of them was sent and none got a {@code 200}; one where nothing was sent tells nothing.
 */
record LoadSecond(Instant second, List<LoadRequest> requests) {

    static List<LoadSecond> of(List<LoadRequest> requests) {
        Map<Instant, List<LoadRequest>> bySecond = requests.stream().collect(Collectors.groupingBy(
                request -> request.scheduledAt().truncatedTo(ChronoUnit.SECONDS), TreeMap::new, Collectors.toList()));
        return bySecond.entrySet().stream().map(entry -> new LoadSecond(entry.getKey(), entry.getValue())).toList();
    }

    boolean unavailable() {
        return requests.stream().anyMatch(LoadRequest::sent) && requests.stream().noneMatch(LoadRequest::answered);
    }

    long count(Predicate<LoadRequest> kind) {
        return requests.stream().filter(kind).count();
    }
}
