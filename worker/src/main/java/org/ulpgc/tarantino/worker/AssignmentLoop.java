package org.ulpgc.tarantino.worker;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.model.Assignment;
import org.ulpgc.tarantino.common.model.WorkerRegistration;
import org.ulpgc.tarantino.common.mongo.WorkerRegistry;
import org.ulpgc.tarantino.common.operations.RoleLog;
import org.ulpgc.tarantino.common.roles.Role;
import org.ulpgc.tarantino.common.roles.RoleNames;
import org.ulpgc.tarantino.common.roles.RoleState;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * One beat of the thread {@code assignment} (SPEC §13.2): “Beat as a worker” with the roles that are {@code ACTIVE},
 * then start each assigned role that is {@code STOPPED} and stop each unassigned one that is {@code ACTIVE}, leaving a
 * role that is starting or stopping to the next beat. If MongoDB does not answer, the roles keep running as they are,
 * and a role that fails to start or stop does not keep the others from following the assignment.
 * <p>
 * Each change of state leaves its own {@code role} line (SPEC §4.8 and §13.3), with the number of the assignment that
 * asked for it. A start always passes through {@code STARTING} and a stop through {@code STOPPING}, so the loop writes
 * those lines as soon as {@code start()} or {@code stop()} returns, followed by the state the role reached during the
 * call. What a role finishes later on its own thread is one more change, which the next look writes: at the start of a
 * beat, before the assignment can move the role again, and at its end.
 */
final class AssignmentLoop implements Runnable {

    private static final Logger LOGGER = LoggerFactory.getLogger(AssignmentLoop.class);
    private static final int NO_ASSIGNMENT_YET = 0;

    private final WorkerRegistry registry;
    private final WorkerRegistration registration;
    private final Map<String, Role> roles;
    private final RoleLog log;
    private final Map<String, RoleState> lastSeen = new HashMap<>();
    private final Map<String, Integer> askedBy = new HashMap<>();
    private int assignmentNumber = NO_ASSIGNMENT_YET;
    private boolean assigning = true;

    AssignmentLoop(WorkerRegistry registry, WorkerRegistration registration, Map<String, Role> roles, RoleLog log) {
        this.registry = registry;
        this.registration = registration;
        this.roles = inRoleOrder(roles);
        this.log = log;
        roles.keySet().forEach(name -> lastSeen.put(name, RoleState.STOPPED));
    }

    @Override
    public void run() {
        writeRoleLines();
        try {
            beat().ifPresent(this::apply);
        } catch (RuntimeException e) {
            LOGGER.warn("Could not beat as worker {}, its roles keep running: {}", registration.identity().workerId(), e.getMessage());
        }
        writeRoleLines();
    }

    /** From now on no assignment starts or stops a role, so the worker can stop them all; a beat under way ends first. */
    synchronized void stopAssigning() {
        assigning = false;
    }

    private Optional<Assignment> beat() {
        Optional<Assignment> assignment = registry.beat(registration.identity().workerId(), activeRoles());
        if (assignment.isEmpty()) {
            registry.register(registration);
        }
        return assignment;
    }

    private synchronized void apply(Assignment assignment) {
        assignmentNumber = assignment.number();
        if (!assigning) {
            return;
        }
        roles.forEach((name, role) -> follow(role, assignment.roles().contains(name)));
    }

    private void follow(Role role, boolean assigned) {
        if (assigned && role.state() == RoleState.STOPPED) {
            change(role, role::start, RoleState.STARTING);
        } else if (!assigned && role.state() == RoleState.ACTIVE) {
            change(role, role::stop, RoleState.STOPPING);
        }
    }

    private void change(Role role, Runnable startOrStop, RoleState passedThrough) {
        askedBy.put(role.name(), assignmentNumber);
        try {
            startOrStop.run();
        } catch (RuntimeException e) {
            LOGGER.warn("Role {} did not carry out assignment {}, the next beat tries again: {}", role.name(), assignmentNumber,
                    e.getMessage());
        }
        writeRoleLine(role.name(), passedThrough);
        writeRoleLine(role.name(), role.state());
    }

    private void writeRoleLines() {
        roles.forEach((name, role) -> writeRoleLine(name, role.state()));
    }

    private void writeRoleLine(String name, RoleState now) {
        RoleState before = lastSeen.put(name, now);
        if (before != now) {
            log.write(name, before, now, askedBy.getOrDefault(name, assignmentNumber));
        }
    }

    private List<String> activeRoles() {
        return roles.values().stream()
                .filter(role -> role.state() == RoleState.ACTIVE)
                .map(Role::name)
                .toList();
    }

    private static Map<String, Role> inRoleOrder(Map<String, Role> roles) {
        return RoleNames.ALL.stream()
                .filter(roles::containsKey)
                .collect(Collectors.toMap(Function.identity(), roles::get, (first, second) -> first, LinkedHashMap::new));
    }
}
