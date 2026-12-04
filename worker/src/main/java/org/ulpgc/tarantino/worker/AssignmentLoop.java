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
 * role that is starting or stopping to the next beat, and write a {@code role} line for each change of state since the
 * last beat. If MongoDB does not answer, the roles keep running as they are.
 */
final class AssignmentLoop implements Runnable {

    private static final Logger LOGGER = LoggerFactory.getLogger(AssignmentLoop.class);
    private static final int NO_ASSIGNMENT_YET = 0;

    private final WorkerRegistry registry;
    private final WorkerRegistration registration;
    private final Map<String, Role> roles;
    private final RoleLog log;
    private final Map<String, RoleState> lastSeen = new HashMap<>();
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

    private static void follow(Role role, boolean assigned) {
        if (assigned && role.state() == RoleState.STOPPED) {
            role.start();
        } else if (!assigned && role.state() == RoleState.ACTIVE) {
            role.stop();
        }
    }

    private void writeRoleLines() {
        roles.forEach((name, role) -> {
            RoleState now = role.state();
            RoleState before = lastSeen.put(name, now);
            if (before != now) {
                log.write(name, before, now, assignmentNumber);
            }
        });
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
