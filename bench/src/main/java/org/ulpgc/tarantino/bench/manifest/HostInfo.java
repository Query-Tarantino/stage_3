package org.ulpgc.tarantino.bench.manifest;

import com.sun.management.OperatingSystemMXBean;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * A computer of a run (SPEC §9): CPU, cores, RAM, a disk and the operating system. For the operator machine the disk
 * holds the runs; for a node it holds Docker's data, read over SSH with {@link #ofNode(CommandRunner)}.
 */
public record HostInfo(String cpu, int cores, long memoryBytes, long diskBytes, long freeDiskBytes, String operatingSystem) {

    static final List<String> NODE_HARDWARE = List.of("sh", "-c", String.join("; ",
            "grep -m1 '^model name' /proc/cpuinfo | cut -d: -f2-",
            "nproc",
            "awk '/^MemTotal:/ {print $2}' /proc/meminfo",
            "df -Pk \"$(docker info --format '{{.DockerRootDir}}')\" | awk 'NR == 2 {print $2, $4}'",
            ". /etc/os-release && echo \"$PRETTY_NAME $(uname -r) $(uname -m)\""));
    static final List<String> WINDOWS_CPU = List.of("powershell", "-NoProfile", "-Command", "(Get-CimInstance Win32_Processor).Name");
    static final List<String> MAC_CPU = List.of("sysctl", "-n", "machdep.cpu.brand_string");

    private static final Path LINUX_CPU_INFO = Path.of("/proc/cpuinfo");
    private static final String LINUX_CPU_MODEL = "model name";
    private static final String OS_NAME = System.getProperty("os.name");
    private static final long BYTES_PER_KIB = 1024;
    private static final String SPACES = "\\s+";

    private enum NodeLine { CPU, CORES, MEMORY_KIB, DOCKER_DISK_KIB, OPERATING_SYSTEM }

    public static HostInfo of(CommandRunner runner, Path runsDirectory) {
        FileStore disk = fileStore(runsDirectory);
        OperatingSystemMXBean system = ManagementFactory.getPlatformMXBean(OperatingSystemMXBean.class);
        return new HostInfo(cpu(runner), Runtime.getRuntime().availableProcessors(), system.getTotalMemorySize(),
                space(disk, FileStore::getTotalSpace), space(disk, FileStore::getUsableSpace),
                OS_NAME + " " + System.getProperty("os.version") + " " + System.getProperty("os.arch"));
    }

    /** A Linux node, from {@link #NODE_HARDWARE} run there. */
    public static HostInfo ofNode(CommandRunner node) {
        List<String> lines = node.output(NODE_HARDWARE).lines().map(String::strip).toList();
        if (lines.size() != NodeLine.values().length) {
            throw new IllegalStateException("A node described its hardware in " + lines.size() + " lines: " + lines);
        }
        String[] diskKib = lines.get(NodeLine.DOCKER_DISK_KIB.ordinal()).split(SPACES);
        return new HostInfo(lines.get(NodeLine.CPU.ordinal()), Integer.parseInt(lines.get(NodeLine.CORES.ordinal())),
                Long.parseLong(lines.get(NodeLine.MEMORY_KIB.ordinal())) * BYTES_PER_KIB,
                Long.parseLong(diskKib[0]) * BYTES_PER_KIB, Long.parseLong(diskKib[1]) * BYTES_PER_KIB,
                lines.get(NodeLine.OPERATING_SYSTEM.ordinal()));
    }

    private static String cpu(CommandRunner runner) {
        String osName = OS_NAME.toLowerCase(Locale.ROOT);
        if (osName.startsWith("windows")) {
            return commandCpu(runner, WINDOWS_CPU);
        }
        if (osName.startsWith("mac")) {
            return commandCpu(runner, MAC_CPU);
        }
        return linuxCpu();
    }

    private static String commandCpu(CommandRunner runner, List<String> command) {
        try {
            String model = runner.output(command).strip();
            return model.isBlank() ? System.getProperty("os.arch") : model;
        } catch (RuntimeException unavailable) {
            return System.getProperty("os.arch");
        }
    }

    private static String linuxCpu() {
        try {
            return Files.readAllLines(LINUX_CPU_INFO).stream()
                    .filter(line -> line.startsWith(LINUX_CPU_MODEL))
                    .map(line -> line.substring(line.indexOf(':') + 1).strip())
                    .findFirst()
                    .orElse("");
        } catch (IOException e) {
            return System.getProperty("os.arch");
        }
    }

    private static FileStore fileStore(Path directory) {
        try {
            return Files.getFileStore(directory);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static long space(FileStore disk, SpaceReading reading) {
        try {
            return reading.bytes(disk);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @FunctionalInterface
    private interface SpaceReading {

        long bytes(FileStore disk) throws IOException;
    }
}
