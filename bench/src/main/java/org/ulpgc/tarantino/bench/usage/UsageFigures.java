package org.ulpgc.tarantino.bench.usage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.record.NodeHostSample;
import org.ulpgc.tarantino.bench.usage.NodeSamples.ProcessSample;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.ToDoubleFunction;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;

/**
 * The resource measures of one node in one window (SPEC §9, Resource use), one value each: the node's CPU and memory,
 * the mean of its samples; its network traffic, the MiB its counters moved between the first and the last sample of
 * the window and the MiB/s that makes; and the CPU and memory of each of its processes, the mean of the window, and the
 * memory's maximum.
 */
final class UsageFigures {

    static final String NODE_CPU = "node_cpu";
    static final String NODE_MEMORY = "node_memory";
    static final String NODE_NETWORK_IN = "node_network_in";
    static final String NODE_NETWORK_OUT = "node_network_out";
    static final String NODE_NETWORK_IN_MIB = "node_network_in_mib";
    static final String NODE_NETWORK_OUT_MIB = "node_network_out_mib";
    static final String PROCESS_CPU = "process_cpu";
    static final String PROCESS_MEMORY = "process_memory";
    static final String PROCESS_MEMORY_MAX = "process_memory_max";
    static final String PERCENT_OF_ONE_CORE = "%";
    static final String MIB = "MiB";
    static final String MIB_PER_SECOND = "MiB/s";

    private static final Logger LOGGER = LoggerFactory.getLogger(UsageFigures.class);
    private static final double BYTES_PER_MIB = 1 << 20;
    private static final double NANOS_PER_SECOND = 1_000_000_000.0;
    private static final int TRAFFIC_SAMPLES = 2;

    /** A measure of the window, with its unit. */
    record Figure(String metric, double value, String unit) {
    }

    private UsageFigures() {
    }

    static List<Figure> ofNode(List<NodeHostSample> samples, UsageWindow window) {
        List<NodeHostSample> inside = samples.stream().filter(sample -> window.contains(sample.at())).toList();
        if (inside.isEmpty()) {
            return List.of();
        }
        List<Figure> figures = new ArrayList<>(List.of(
                new Figure(NODE_CPU, mean(inside, NodeHostSample::cpuPercent), PERCENT_OF_ONE_CORE),
                new Figure(NODE_MEMORY, mean(inside, sample -> mib(sample.memoryUsedBytes())), MIB)));
        figures.addAll(traffic(inside, NODE_NETWORK_IN, NODE_NETWORK_IN_MIB, NodeHostSample::receivedBytes));
        figures.addAll(traffic(inside, NODE_NETWORK_OUT, NODE_NETWORK_OUT_MIB, NodeHostSample::sentBytes));
        return figures;
    }

    static Map<String, List<Figure>> ofProcesses(List<ProcessSample> samples, UsageWindow window) {
        return samples.stream().filter(sample -> window.contains(sample.at()))
                .collect(Collectors.groupingBy(ProcessSample::process, TreeMap::new, Collectors.collectingAndThen(
                        Collectors.toList(), UsageFigures::ofProcess)));
    }

    private static List<Figure> ofProcess(List<ProcessSample> samples) {
        return List.of(
                new Figure(PROCESS_CPU, mean(samples, ProcessSample::cpuPercent), PERCENT_OF_ONE_CORE),
                new Figure(PROCESS_MEMORY, mean(samples, sample -> mib(sample.memoryBytes())), MIB),
                new Figure(PROCESS_MEMORY_MAX, samples.stream().mapToDouble(sample -> mib(sample.memoryBytes())).max()
                        .orElseThrow(), MIB));
    }

    private static List<Figure> traffic(List<NodeHostSample> inside, String rate, String total, ToLongFunction<NodeHostSample> counter) {
        if (inside.size() < TRAFFIC_SAMPLES) {
            return List.of();
        }
        NodeHostSample first = inside.getFirst();
        NodeHostSample last = inside.getLast();
        long bytes = counter.applyAsLong(last) - counter.applyAsLong(first);
        double seconds = Duration.between(first.at(), last.at()).toNanos() / NANOS_PER_SECOND;
        if (bytes < 0 || seconds <= 0) {
            LOGGER.warn("No {} between {} and {}: the counter went from {} to {}", total, first.at(), last.at(),
                    counter.applyAsLong(first), counter.applyAsLong(last));
            return List.of();
        }
        return List.of(new Figure(rate, mib(bytes) / seconds, MIB_PER_SECOND), new Figure(total, mib(bytes), MIB));
    }

    private static <T> double mean(List<T> samples, ToDoubleFunction<T> value) {
        return samples.stream().mapToDouble(value).average().orElseThrow();
    }

    private static double mib(long bytes) {
        return bytes / BYTES_PER_MIB;
    }
}
