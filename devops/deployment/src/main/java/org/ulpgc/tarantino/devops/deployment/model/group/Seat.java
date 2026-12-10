package org.ulpgc.tarantino.devops.deployment.model.group;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** The five places of a group and the processes each brings in configuration {@code W4} (SPEC §14.3). */
public enum Seat {
    OPERATOR(List.of()),
    N1(List.of(Process.WORKER, Process.CONTROL, Process.MONGO, Process.CONSUL_SERVER, Process.GATEWAY)),
    N2(List.of(Process.WORKER, Process.CONTROL, Process.MONGO, Process.CONSUL_SERVER, Process.GATEWAY)),
    N3(List.of(Process.WORKER, Process.CONTROL, Process.MONGO, Process.CONSUL_SERVER)),
    N4(List.of(Process.WORKER, Process.CONSUL_CLIENT));

    /** The seats whose MongoDB and Consul servers every node needs before it starts (SPEC §2.4). */
    public static final List<Seat> QUORUM = List.of(N1, N2, N3);

    private final List<Process> processes;

    Seat(List<Process> processes) {
        this.processes = processes;
    }

    public List<Process> processes() {
        return processes;
    }

    public boolean node() {
        return this != OPERATOR;
    }

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Seat of(String id) {
        return Arrays.stream(values()).filter(seat -> seat.id().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("A seat is operator, n1, n2, n3 or n4: " + id));
    }

    /** A process of a node, named as the profiles of {@code cluster/compose.node.yml} (SPEC §2.4). */
    public enum Process {
        WORKER("worker"),
        CONTROL("control"),
        MONGO("mongo"),
        CONSUL_SERVER("consul-server"),
        CONSUL_CLIENT("consul-client"),
        GATEWAY("gateway");

        private final String profile;

        Process(String profile) {
            this.profile = profile;
        }

        public String profile() {
            return profile;
        }
    }
}
