package org.ulpgc.tarantino.devops.deployment.commands;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.devops.deployment.adapters.FileMachineStore;
import org.ulpgc.tarantino.devops.deployment.adapters.FileRegistryStore;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.LocalMachine;
import org.ulpgc.tarantino.devops.deployment.model.group.RegistryAddress;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;
import org.ulpgc.tarantino.devops.deployment.model.group.SeatState;
import org.ulpgc.tarantino.devops.deployment.model.roles.ClusterRoles;
import org.ulpgc.tarantino.devops.deployment.model.roles.ClusterWorker;
import org.ulpgc.tarantino.devops.deployment.ports.ControlClient;
import org.ulpgc.tarantino.devops.deployment.ports.RegistryClient;

import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GroupRolesTest {

    @TempDir
    Path home;

    private final List<String> assigned = new ArrayList<>();

    @Test
    void marksAsNeededTheRolesNoAliveWorkerHasActive() {
        ClusterRoles roles = ClusterRoles.of("local", "control-n1", "10.0.0.11:27017", List.of(
                new ClusterWorker("n1-w1", "n1", "10.0.0.11", 7000, true, List.of("crawler", "query"), List.of("crawler", "query"), 1),
                new ClusterWorker("n2-w1", "n2", "10.0.0.12", 7000, false, List.of("indexer"), List.of("indexer"), 1)));

        assertEquals(List.of("indexer"), roles.needed());
    }

    @Test
    void changesOnlyThisComputersWorkersAndOnlyToTheThreeRoles() {
        GroupRoles roles = new GroupRoles(seatedOn(Seat.N2), new RecordingControl());

        roles.assign("n2-w1", List.of("indexer", "query"));

        assertEquals(List.of("n2-w1 [indexer, query]"), assigned);
        assertThrows(IllegalArgumentException.class, () -> roles.assign("n1-w1", List.of("query")));
        assertThrows(IllegalArgumentException.class, () -> roles.assign("n2-w1", List.of("query", "query")));
        assertThrows(IllegalArgumentException.class, () -> roles.assign("n2-w1", List.of("gateway")));
    }

    private Enrollment seatedOn(Seat seat) {
        FileMachineStore machines = new FileMachineStore(home);
        Enrollment enrollment = new Enrollment(new LocalMachine(machines.identity(), "pc", "10.0.0.12"), 7071, machines,
                new HostedGroupRegistry(new FileRegistryStore(home)), unusedRegistry(), Clock.systemUTC());
        enrollment.create("A");
        enrollment.claim(seat);
        return enrollment;
    }

    private static RegistryClient unusedRegistry() {
        return new RegistryClient() {
            @Override
            public Group offer(RegistryAddress registry) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Group join(RegistryAddress registry, String groupId, LocalMachine machine) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Group seat(RegistryAddress registry, String groupId, LocalMachine machine, Seat seat) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Group report(RegistryAddress registry, String groupId, LocalMachine machine,
                         SeatState state, List<String> roles) {
                throw new UnsupportedOperationException();
            }
        };
    }

    private final class RecordingControl implements ControlClient {
        @Override
        public ClusterRoles roles(List<String> gateways, String mongoUri) {
            return ClusterRoles.of("local", null, null, List.of());
        }

        @Override
        public List<ClusterWorker> workers(List<String> gateways) {
            return List.of();
        }

        @Override
        public ClusterWorker assign(List<String> gateways, String workerId, List<String> roles) {
            assigned.add(workerId + " " + roles);
            return new ClusterWorker(workerId, workerId.substring(0, 2), "10.0.0.12", 7000, true, roles, List.of(), 2);
        }
    }
}
