package org.ulpgc.tarantino.devops.deployment.model.group;

import java.time.Instant;
import java.util.List;

/** One computer of a group: who it is, where it is, its seat and the roles its worker reports active (SPEC §14.3). */
public record Member(String machineId, String hostname, String address, Instant joinedAt, Seat seat, SeatState seatState,
                     List<String> roles) {

    public Member {
        roles = List.copyOf(roles);
    }

    public static Member joined(String machineId, String hostname, String address, Instant now) {
        return new Member(machineId, hostname, address, now, null, SeatState.PENDING, List.of());
    }

    public Member seated(Seat chosen) {
        return new Member(machineId, hostname, address, joinedAt, chosen, chosen.node() ? SeatState.PREPARING : SeatState.RUNNING, List.of());
    }

    public Member unseated() {
        return new Member(machineId, hostname, address, joinedAt, null, SeatState.PENDING, List.of());
    }

    public Member reported(SeatState state, List<String> activeRoles, String currentAddress) {
        return new Member(machineId, hostname, currentAddress, joinedAt, seat, state, activeRoles);
    }

    public boolean holds(Seat wanted) {
        return wanted == seat;
    }
}
