package org.ulpgc.tarantino.frontend.adapters.http;

import io.javalin.Javalin;
import io.javalin.http.Context;
import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.devops.deployment.adapters.peer.PeerMessages;
import org.ulpgc.tarantino.devops.deployment.adapters.peer.PeerMessages.DesignRequest;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.adapters.peer.PeerMessages.JoinRequest;
import org.ulpgc.tarantino.devops.deployment.adapters.peer.PeerMessages.SeatRequest;
import org.ulpgc.tarantino.devops.deployment.adapters.peer.PeerMessages.StateRequest;
import org.ulpgc.tarantino.devops.deployment.commands.HostedGroupRegistry;
import org.ulpgc.tarantino.devops.deployment.model.group.Member;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.ulpgc.tarantino.frontend.adapters.http.EnrollmentProblems.translated;

/** The registry's routes of the peer API, for the other computers of the group (SPEC §14.3 and §14.4). */
public final class PeerApi {

    private static final int NOT_FOUND = 404;

    private final HostedGroupRegistry registry;
    private final Clock clock;

    public PeerApi(HostedGroupRegistry registry, Clock clock) {
        this.registry = registry;
        this.clock = clock;
    }

    public void register(Javalin app) {
        app.get(PeerMessages.GROUP, context -> registry.group().ifPresentOrElse(context::json, () -> context.status(NOT_FOUND)));
        app.post(PeerMessages.MEMBERS, this::join);
        app.put(PeerMessages.SEAT, this::seat);
        app.put(PeerMessages.STATE, this::state);
        app.put(PeerMessages.DESIGN, this::design);
    }

    private void join(Context context) {
        JoinRequest request = context.bodyAsClass(JoinRequest.class);
        required(request.groupId(), request.machineId(), request.machineKey(), request.hostname(), request.address());
        Member joining = Member.joined(request.machineId(), request.hostname(), request.address(), clock.instant()).atPeerPort(request.peerPort());
        context.json(translated(() -> registry.join(request.groupId(), joining, request.machineKey())));
    }

    private void seat(Context context) {
        SeatRequest request = context.bodyAsClass(SeatRequest.class);
        required(request.groupId());
        String machineId = context.pathParam(PeerMessages.MACHINE_ID);
        String key = context.header(PeerMessages.MACHINE_KEY);
        context.json(translated(() -> request.seat() == null
                ? registry.release(request.groupId(), machineId, key)
                : registry.claim(request.groupId(), machineId, key, request.seat())));
    }

    private void state(Context context) {
        StateRequest request = context.bodyAsClass(StateRequest.class);
        required(request.groupId(), request.seatState(), request.address());
        List<String> roles = Optional.ofNullable(request.roles()).orElse(List.of());
        context.json(translated(() -> registry.report(request.groupId(), context.pathParam(PeerMessages.MACHINE_ID),
                context.header(PeerMessages.MACHINE_KEY), request.seatState(), roles, request.address(), request.peerPort())));
    }

    private void design(Context context) {
        DesignRequest request = context.bodyAsClass(DesignRequest.class);
        required(request.groupId(), request.machineId(), request.design());
        if (!Group.DESIGNS.contains(request.design())) {
            throw new ProblemException(ProblemCode.INVALID_PARAMETER, "design", "A design is local or grid");
        }
        context.json(translated(() -> registry.design(request.groupId(), request.machineId(), context.header(PeerMessages.MACHINE_KEY), request.design())));
    }

    private static void required(Object... fields) {
        if (Stream.of(fields).anyMatch(field -> field == null || field.toString().isBlank())) {
            throw new ProblemException(ProblemCode.MISSING_PARAMETER, "body", "The request lacks a field of SPEC §14.4");
        }
    }
}
