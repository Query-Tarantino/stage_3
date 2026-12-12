package org.ulpgc.tarantino.devops.deployment.adapters.peer;

import org.ulpgc.tarantino.devops.deployment.model.group.Seat;
import org.ulpgc.tarantino.devops.deployment.model.group.SeatState;

import java.util.List;

/** The paths, header and bodies of the group's peer API (SPEC §14.4). */
public final class PeerMessages {

    public static final String GROUP = "/peer/group";
    public static final String MEMBERS = GROUP + "/members";
    public static final String SEAT = MEMBERS + "/{machine_id}/seat";
    public static final String STATE = MEMBERS + "/{machine_id}/state";
    public static final String MACHINE_KEY = "X-Tarantino-Machine-Key";
    public static final String DESIGN = GROUP + "/design";
    public static final String OPERATIONS = "/peer/operations/{operation}";
    public static final String JOB = "/peer/jobs/{job_id}";
    public static final String JOB_LOG = JOB + "/log";
    public static final String MACHINE_ID = "machine_id";

    private PeerMessages() {
    }

    public static String seat(String machineId) {
        return SEAT.replace("{" + MACHINE_ID + "}", machineId);
    }

    public static String state(String machineId) {
        return STATE.replace("{" + MACHINE_ID + "}", machineId);
    }

    public record JoinRequest(String groupId, String machineId, String machineKey, String hostname, String address, int peerPort) {
    }

    /** A seat to claim, or null to give this computer's back. */
    public record DesignRequest(String groupId, String machineId, String design) {
    }

    public record SeatRequest(String groupId, Seat seat) {
    }

    public record StateRequest(String groupId, SeatState seatState, List<String> roles, String address, int peerPort) {
    }
}
