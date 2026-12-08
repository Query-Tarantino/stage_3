package org.ulpgc.tarantino.bench.availability;

import org.ulpgc.tarantino.bench.fault.LoadRequest;
import org.ulpgc.tarantino.bench.stats.SummaryStats;

import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The figures of one period of the load that come from the requests alone (SPEC §8.4): how they ended, how late the
 * generator sent them, the latency of the answers and the seconds without any {@code 200}.
 */
record PeriodFigures(List<LoadRequest> requests) {

    static final String REQUESTS = "requests";
    static final String SECONDS = "s";
    static final String MILLISECONDS = "ms";
    static final String REQUESTS_OK = "requests_ok";
    static final String REQUESTS_FAILED = "requests_failed";
    static final String REQUESTS_TIMEOUT = "requests_timeout";
    static final String REQUESTS_SATURATED = "requests_saturated";
    static final String INCORRECT_RESPONSES = "incorrect_responses";
    static final String START_LAG_P99 = "start_lag_p99";
    static final String LATENCY_P50 = "latency_p50";
    static final String LATENCY_P95 = "latency_p95";
    static final String LATENCY_MAX = "latency_max";
    static final String UNAVAILABLE_SECONDS = "unavailable_seconds";
    static final String LONGEST_OUTAGE_SECONDS = "longest_outage_seconds";

    /** Each metric of the period with its value and unit, in the order {@code summary.csv} lists them. */
    Map<String, Figure> figures() {
        Map<String, Figure> figures = new LinkedHashMap<>();
        figures.put(REQUESTS_OK, new Figure(requests.stream().filter(LoadRequest::answered).count(), REQUESTS));
        figures.put(REQUESTS_FAILED, new Figure(requests.stream().filter(LoadRequest::failed).count(), REQUESTS));
        figures.put(REQUESTS_TIMEOUT, new Figure(requests.stream().filter(LoadRequest::timedOut).count(), REQUESTS));
        figures.put(REQUESTS_SATURATED, new Figure(requests.stream().filter(request -> !request.sent()).count(), REQUESTS));
        figures.put(INCORRECT_RESPONSES, new Figure(requests.stream().filter(LoadRequest::incorrect).count(), REQUESTS));
        startLagP99().ifPresent(lag -> figures.put(START_LAG_P99, new Figure(lag, MILLISECONDS)));
        List<Double> latencies = requests.stream().flatMap(request -> request.latencyMillis().stream()).toList();
        if (!latencies.isEmpty()) {
            SummaryStats.Metrics latency = SummaryStats.calculate(latencies);
            figures.put(LATENCY_P50, new Figure(latency.p50(), MILLISECONDS));
            figures.put(LATENCY_P95, new Figure(latency.p95(), MILLISECONDS));
            figures.put(LATENCY_MAX, new Figure(latencies.stream().mapToDouble(Double::doubleValue).max().orElseThrow(), MILLISECONDS));
        }
        List<LoadSecond> seconds = LoadSecond.of(requests);
        figures.put(UNAVAILABLE_SECONDS, new Figure(seconds.stream().filter(LoadSecond::unavailable).count(), SECONDS));
        figures.put(LONGEST_OUTAGE_SECONDS, new Figure(longestOutage(seconds), SECONDS));
        return figures;
    }

    private Optional<Double> startLagP99() {
        List<Double> lags = requests.stream()
                .flatMap(request -> request.startLag().stream())
                .map(lag -> lag.toNanos() / (double) Duration.ofMillis(1).toNanos())
                .toList();
        return lags.isEmpty() ? Optional.empty() : Optional.of(SummaryStats.calculate(lags).p99());
    }

    private static long longestOutage(List<LoadSecond> seconds) {
        long longest = 0;
        long current = 0;
        LoadSecond previous = null;
        for (LoadSecond second : seconds) {
            boolean follows = previous != null && ChronoUnit.SECONDS.between(previous.second(), second.second()) == 1;
            current = second.unavailable() ? (follows && previous.unavailable() ? current + 1 : 1) : 0;
            longest = Math.max(longest, current);
            previous = second;
        }
        return longest;
    }

    /** A value of {@code summary.csv} and its unit. */
    record Figure(double value, String unit) {
    }
}
