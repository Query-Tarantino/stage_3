package org.ulpgc.tarantino.devops.deployment.adapters;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.management.OperatingSystemMXBean;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.devops.core.ports.ProcessRunner;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * This node as {@code deployment.node-facts} describes it (SPEC §14.7): CPU, cores, RAM and disk from the JVM, the OS,
 * {@code docker info}, every container of its Docker as {@code docker inspect} gives it, the interface of its LAN
 * address and, on Linux, that interface's speed. The {@code manifest.json} of a lab run and the checks of
 * {@code integration-test.session-start} read it, in place of {@code cluster/node-facts.sh} over SSH.
 */
public final class LocalNodeFacts {

    private static final Duration DOCKER_TIMEOUT = Duration.ofSeconds(60);
    private static final List<String> DOCKER_INFO = List.of("docker", "info", "--format", "{{json .}}");
    private static final List<String> CONTAINER_IDS = List.of("docker", "ps", "--all", "--quiet");
    private static final Path LINUX_CPU_INFO = Path.of("/proc/cpuinfo");
    private static final String LINUX_CPU_MODEL = "model name";
    private static final String WINDOWS_CPU = "PROCESSOR_IDENTIFIER";
    private static final List<String> MAC_CPU = List.of("sysctl", "-n", "machdep.cpu.brand_string");
    private static final String LINK_SPEED = "/sys/class/net/%s/speed";
    private static final ObjectMapper MAPPER = TarantinoJson.mapper();

    private final ProcessRunner processes;
    private final Path home;
    private final Supplier<Optional<String>> lanAddress;

    public LocalNodeFacts(ProcessRunner processes, Path home, Supplier<Optional<String>> lanAddress) {
        this.processes = processes;
        this.home = home;
        this.lanAddress = lanAddress;
    }

    /** One JSON object, on one line. */
    public String describe() {
        ObjectNode facts = MAPPER.createObjectNode();
        FileStore disk = disk();
        facts.put("cpu", cpu());
        facts.put("cores", Runtime.getRuntime().availableProcessors());
        facts.put("memory_bytes", ManagementFactory.getPlatformMXBean(OperatingSystemMXBean.class).getTotalMemorySize());
        facts.put("disk_bytes", space(disk::getTotalSpace));
        facts.put("free_disk_bytes", space(disk::getUsableSpace));
        facts.put("operating_system", System.getProperty("os.name") + " " + System.getProperty("os.version") + " " + System.getProperty("os.arch"));
        facts.set("docker_info", tree(String.join("\n", docker(DOCKER_INFO))));
        facts.set("containers", containers());
        Optional<String> lanInterface = lanInterface();
        facts.put("interface", lanInterface.orElse(null));
        facts.put("link_speed_mbps", lanInterface.flatMap(LocalNodeFacts::linkSpeed).orElse(null));
        return facts.toString();
    }

    private JsonNode containers() {
        List<String> ids = docker(CONTAINER_IDS).stream().map(String::strip).filter(id -> !id.isEmpty()).toList();
        if (ids.isEmpty()) {
            return MAPPER.createArrayNode();
        }
        return tree(String.join("\n", docker(Stream.concat(Stream.of("docker", "inspect"), ids.stream()).toList())));
    }

    private List<String> docker(List<String> command) {
        List<String> lines = new ArrayList<>();
        int exit = processes.run(command, home, DOCKER_TIMEOUT, lines::add);
        if (exit != 0) {
            throw new IllegalStateException(String.join(" ", command) + " failed with exit code " + exit);
        }
        return lines;
    }

    private String cpu() {
        String osName = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        if (osName.startsWith("windows")) {
            return Optional.ofNullable(System.getenv(WINDOWS_CPU)).orElse("");
        }
        if (osName.startsWith("mac")) {
            List<String> lines = new ArrayList<>();
            processes.run(MAC_CPU, home, DOCKER_TIMEOUT, lines::add);
            return String.join(" ", lines).strip();
        }
        return linuxCpu();
    }

    private static String linuxCpu() {
        try (Stream<String> lines = Files.lines(LINUX_CPU_INFO)) {
            return lines.filter(line -> line.startsWith(LINUX_CPU_MODEL)).map(line -> line.substring(line.indexOf(':') + 1).strip()).findFirst().orElse("");
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }

    private Optional<String> lanInterface() {
        try {
            Optional<String> address = lanAddress.get();
            return address.isEmpty() ? Optional.empty()
                    : Optional.ofNullable(NetworkInterface.getByInetAddress(InetAddress.getByName(address.get()))).map(NetworkInterface::getName);
        } catch (IOException unreadable) {
            return Optional.empty();
        }
    }

    private static Optional<Integer> linkSpeed(String interfaceName) {
        Path speed = Path.of(LINK_SPEED.formatted(interfaceName));
        try {
            int megabitsPerSecond = Integer.parseInt(Files.readString(speed).strip());
            return megabitsPerSecond > 0 ? Optional.of(megabitsPerSecond) : Optional.empty();
        } catch (IOException | NumberFormatException | UnsupportedOperationException unreadable) {
            return Optional.empty();
        }
    }

    private FileStore disk() {
        try {
            Files.createDirectories(home);
            return Files.getFileStore(home);
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }

    private static long space(SpaceReading reading) {
        try {
            return reading.bytes();
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }

    private static JsonNode tree(String json) {
        try {
            return MAPPER.readTree(json);
        } catch (IOException unparseable) {
            throw new UncheckedIOException(unparseable);
        }
    }

    @FunctionalInterface
    private interface SpaceReading {
        long bytes() throws IOException;
    }
}
