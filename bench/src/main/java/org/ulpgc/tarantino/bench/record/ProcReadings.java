package org.ulpgc.tarantino.bench.record;

import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;

/**
 * Turns the lines the host loop of {@code bench record} prints (SPEC §9) into samples: the number of processors once,
 * then every second the {@code cpu} line of {@code /proc/stat}, {@code MemTotal} and {@code MemAvailable} of
 * {@code /proc/meminfo}, the interface's line of {@code /proc/net/dev} and {@link #END_OF_READING}. The CPU is busy
 * time over the time between two readings, so the first reading gives no sample.
 */
public final class ProcReadings {

    static final String END_OF_READING = "end-of-reading";

    private static final String CPU = "cpu ";
    private static final String MEMORY_TOTAL = "MemTotal:";
    private static final String MEMORY_AVAILABLE = "MemAvailable:";
    private static final String INTERFACE_SEPARATOR = ":";
    private static final String FIELDS = "\s+";
    private static final int IDLE = 3;
    private static final int IO_WAIT = 4;
    private static final int COUNTED_CPU_FIELDS = 8;
    private static final int SENT_FIELD = 8;
    private static final long KIBIBYTE = 1024;
    private static final double PERCENT = 100;

    private int processors;
    private CpuTimes previousCpu;
    private CpuTimes cpu;
    private long memoryTotalBytes;
    private long memoryAvailableBytes;
    private long receivedBytes;
    private long sentBytes;

    public Optional<NodeHostSample> read(String line, Instant arrivedAt) {
        String text = line.strip();
        if (text.equals(END_OF_READING)) {
            return endOfReading(arrivedAt);
        }
        if (processors == 0 && text.chars().allMatch(Character::isDigit) && !text.isEmpty()) {
            processors = Integer.parseInt(text);
        } else if (text.startsWith(CPU)) {
            cpu = CpuTimes.of(fields(text.substring(CPU.length())));
        } else if (text.startsWith(MEMORY_TOTAL)) {
            memoryTotalBytes = kibibytes(text.substring(MEMORY_TOTAL.length()));
        } else if (text.startsWith(MEMORY_AVAILABLE)) {
            memoryAvailableBytes = kibibytes(text.substring(MEMORY_AVAILABLE.length()));
        } else if (text.contains(INTERFACE_SEPARATOR)) {
            long[] counters = fields(text.substring(text.indexOf(INTERFACE_SEPARATOR) + 1));
            receivedBytes = counters[0];
            sentBytes = counters[SENT_FIELD];
        }
        return Optional.empty();
    }

    private Optional<NodeHostSample> endOfReading(Instant arrivedAt) {
        CpuTimes before = previousCpu;
        previousCpu = cpu;
        if (before == null || cpu == null || cpu.total() <= before.total()) {
            return Optional.empty();
        }
        double busyShare = (double) (cpu.busy() - before.busy()) / (cpu.total() - before.total());
        return Optional.of(new NodeHostSample(arrivedAt, busyShare * Math.max(processors, 1) * PERCENT,
                memoryTotalBytes - memoryAvailableBytes, receivedBytes, sentBytes));
    }

    private static long kibibytes(String value) {
        return fields(value.replace("kB", ""))[0] * KIBIBYTE;
    }

    private static long[] fields(String text) {
        return Arrays.stream(text.strip().split(FIELDS)).mapToLong(Long::parseLong).toArray();
    }

    private record CpuTimes(long total, long busy) {

        static CpuTimes of(long[] fields) {
            long total = Arrays.stream(fields).limit(COUNTED_CPU_FIELDS).sum();
            return new CpuTimes(total, total - fields[IDLE] - fields[IO_WAIT]);
        }
    }
}
