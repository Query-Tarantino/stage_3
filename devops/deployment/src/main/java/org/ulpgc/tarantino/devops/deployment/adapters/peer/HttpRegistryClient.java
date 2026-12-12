package org.ulpgc.tarantino.devops.deployment.adapters.peer;

import com.fasterxml.jackson.databind.JsonNode;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.devops.deployment.adapters.peer.PeerMessages.DesignRequest;
import org.ulpgc.tarantino.devops.deployment.adapters.peer.PeerMessages.JoinRequest;
import org.ulpgc.tarantino.devops.deployment.adapters.peer.PeerMessages.SeatRequest;
import org.ulpgc.tarantino.devops.deployment.adapters.peer.PeerMessages.StateRequest;
import org.ulpgc.tarantino.devops.deployment.model.group.EnrollmentException;
import org.ulpgc.tarantino.devops.deployment.model.group.EnrollmentException.Reason;
import org.ulpgc.tarantino.devops.deployment.model.group.Group;
import org.ulpgc.tarantino.devops.deployment.model.group.LocalMachine;
import org.ulpgc.tarantino.devops.deployment.model.group.RegistryAddress;
import org.ulpgc.tarantino.devops.deployment.model.group.Seat;
import org.ulpgc.tarantino.devops.deployment.model.group.SeatState;
import org.ulpgc.tarantino.devops.deployment.ports.RegistryClient;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** The registry's peer API over HTTP (SPEC §14.4). */
public final class HttpRegistryClient implements RegistryClient {

    private static final Duration TIMEOUT = Duration.ofSeconds(3);
    private static final int OK = 200;
    private static final Map<String, Reason> REASONS = Map.of(
            ProblemCode.NOT_A_MEMBER.name(), Reason.NOT_A_MEMBER,
            ProblemCode.SEAT_TAKEN.name(), Reason.SEAT_TAKEN);

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();

    @Override
    public Group offer(RegistryAddress registry) {
        return send(registry, HttpRequest.newBuilder(uri(registry, PeerMessages.GROUP)).GET());
    }

    @Override
    public Group join(RegistryAddress registry, String groupId, LocalMachine machine) {
        JoinRequest request = new JoinRequest(groupId, machine.machineId(), machine.key(), machine.hostname(), machine.address(), machine.peerPort());
        return send(registry, HttpRequest.newBuilder(uri(registry, PeerMessages.MEMBERS)).POST(json(request)));
    }

    @Override
    public Group seat(RegistryAddress registry, String groupId, LocalMachine machine, Seat seat) {
        return send(registry, authenticated(registry, PeerMessages.seat(machine.machineId()), machine).PUT(json(new SeatRequest(groupId, seat))));
    }

    @Override
    public Group design(RegistryAddress registry, String groupId, LocalMachine machine, String design) {
        DesignRequest request = new DesignRequest(groupId, machine.machineId(), design);
        return send(registry, authenticated(registry, PeerMessages.DESIGN, machine).PUT(json(request)));
    }

    @Override
    public Group report(RegistryAddress registry, String groupId, LocalMachine machine, SeatState state, List<String> roles) {
        StateRequest request = new StateRequest(groupId, state, roles, machine.address(), machine.peerPort());
        return send(registry, authenticated(registry, PeerMessages.state(machine.machineId()), machine).PUT(json(request)));
    }

    private Group send(RegistryAddress registry, HttpRequest.Builder request) {
        HttpResponse<String> response = exchange(request.timeout(TIMEOUT).build());
        if (response.statusCode() == OK) {
            return TarantinoJson.read(response.body(), Group.class);
        }
        JsonNode problem = TarantinoJson.read(response.body(), JsonNode.class);
        Reason reason = REASONS.getOrDefault(problem.path("code").asText(), Reason.NO_GROUP);
        throw new EnrollmentException(reason, problem.path("detail").asText(), reason == Reason.NO_GROUP ? null : offer(registry));
    }

    private HttpResponse<String> exchange(HttpRequest request) {
        try {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException unreachable) {
            throw new UncheckedIOException("The group's registry at " + request.uri().getAuthority() + " does not answer", unreachable);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new UncheckedIOException(new IOException("Interrupted while asking the group's registry", interrupted));
        }
    }

    private static HttpRequest.Builder authenticated(RegistryAddress registry, String path, LocalMachine machine) {
        return HttpRequest.newBuilder(uri(registry, path)).header(PeerMessages.MACHINE_KEY, machine.key());
    }

    private static HttpRequest.BodyPublisher json(Object body) {
        return HttpRequest.BodyPublishers.ofString(TarantinoJson.write(body));
    }

    private static URI uri(RegistryAddress registry, String path) {
        return URI.create(registry.base() + path);
    }
}
