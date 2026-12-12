package org.ulpgc.tarantino.devops.monitor.adapters.samples;

import org.ulpgc.tarantino.devops.core.ports.ProcessRunner;
import org.ulpgc.tarantino.devops.deployment.model.deploy.DockerMode;
import org.ulpgc.tarantino.devops.deployment.ports.NodeEngine;
import org.ulpgc.tarantino.devops.monitor.ports.SampleStreams;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * {@code monitor.node-samples} with this computer's Docker (SPEC §14.7): {@code docker stats} for the containers, and
 * for the host {@link ProcHostLoop} on Docker Engine or the same loop inside Docker's VM on Docker Desktop.
 */
public final class DockerSampleStreams implements SampleStreams {

    private static final String DOCKER = "docker";
    private static final Duration LONGEST_RECORDING = Duration.ofDays(1);
    private static final Duration QUICK = Duration.ofSeconds(30);
    private static final String WORKER_IMAGE = "tarantino-worker";
    private static final String VM_INTERFACE = "eth0";
    private static final String VM_LOOP = "nproc; while :; do grep '^cpu ' /proc/stat; grep -E '^(MemTotal|MemAvailable):' /proc/meminfo; "
            + "grep -E '^ *" + VM_INTERFACE + ":' /proc/net/dev; echo " + ProcHostLoop.END_OF_READING + "; sleep 1; done";
    private static final String SOURCE = "source ";
    private static final String HOST = "host";
    private static final String DOCKER_VM = "docker-vm";

    private final ProcessRunner processes;
    private final Path home;
    private final NodeEngine engine;
    private final ProcHostLoop procLoop;
    private final Supplier<Optional<String>> lanAddress;

    public DockerSampleStreams(ProcessRunner processes, Path home, NodeEngine engine, ProcHostLoop procLoop, Supplier<Optional<String>> lanAddress) {
        this.processes = processes;
        this.home = home;
        this.engine = engine;
        this.procLoop = procLoop;
        this.lanAddress = lanAddress;
    }

    @Override
    public int containers(Consumer<String> lines) {
        return processes.run(List.of(DOCKER, "stats", "--format", "{{json .}}"), home, LONGEST_RECORDING, lines);
    }

    @Override
    public int host(Consumer<String> lines) {
        if (engine.mode() == DockerMode.ENGINE) {
            lines.accept(SOURCE + HOST);
            return procLoop.print(lanInterface(), lines);
        }
        lines.accept(SOURCE + DOCKER_VM);
        return insideTheVm(lines);
    }

    private int insideTheVm(Consumer<String> lines) {
        String container = "tarantino-node-samples-" + UUID.randomUUID();
        try {
            return processes.run(List.of(DOCKER, "run", "--rm", "--name", container, "--network", "host", "--entrypoint", "sh",
                    workerImage(lines), "-c", VM_LOOP), home, LONGEST_RECORDING, lines);
        } finally {
            removeEvenWhenStopped(container);
        }
    }

    private void removeEvenWhenStopped(String container) {
        boolean stopped = Thread.interrupted();
        processes.run(List.of(DOCKER, "rm", "--force", container), home, QUICK, line -> { });
        if (stopped) {
            Thread.currentThread().interrupt();
        }
    }

    private String workerImage(Consumer<String> lines) {
        return engine.images(lines).stream().filter(image -> image.contains(WORKER_IMAGE)).findFirst()
                .orElseThrow(() -> new IllegalStateException("node.env names no worker image to read Docker's VM with"));
    }

    private String lanInterface() {
        String address = lanAddress.get().orElseThrow(() -> new IllegalStateException("This computer has no LAN address"));
        try {
            return Optional.ofNullable(NetworkInterface.getByInetAddress(InetAddress.getByName(address))).map(NetworkInterface::getName)
                    .orElseThrow(() -> new IllegalStateException("No interface has the LAN address " + address));
        } catch (UnknownHostException | SocketException unreadable) {
            throw new IllegalStateException("Cannot find the interface of " + address, unreadable);
        }
    }
}
