package org.ulpgc.tarantino.devops.deployment.model.deploy;

import org.ulpgc.tarantino.devops.deployment.model.group.Group;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * The design, configuration and variants a seat comes up in: the ones {@code deployment.deploy} gives, or the group's
 * design and {@code W4} without variants (SPEC §4.7, §14.7). A variant is {@code <variable>=<value>} of a variable that
 * {@code cluster/deploy.sh} took from its environment, with a value that variable accepts.
 */
public record DeploymentChoice(String design, String configuration, Map<String, String> variants) {

    public static final String FIRST_CONFIGURATION = "W4";
    public static final String CANDIDATES = "TARANTINO_CANDIDATES";
    public static final Set<String> BUILT_IN_CANDIDATES = Set.of("none", "mirror");
    private static final int MOST_GRID_BACKUPS = 6;
    private static final Map<String, Predicate<String>> VALID_VALUES = Map.of(
            CANDIDATES, value -> value.matches("[a-zA-Z0-9_-]+(?:[.]txt)?"),
            "TARANTINO_INDEX_BATCH", DeploymentChoice::positive,
            "TARANTINO_DOCUMENT_REPLICAS", DeploymentChoice::positive,
            "TARANTINO_GRID_BACKUPS", value -> inRange(value, 0, MOST_GRID_BACKUPS),
            "TARANTINO_ROUTING", Set.of("readiness", "liveness")::contains,
            "TARANTINO_GATEWAY_RETRY", Set.of("on", "off")::contains);
    public static final Set<String> VARIANTS = VALID_VALUES.keySet();
    private static final String ASSIGNMENT = "=";
    private static final int POSITIONAL = 2;

    public DeploymentChoice {
        if (!Group.DESIGNS.contains(design)) {
            throw new IllegalArgumentException("A design is local or grid: " + design);
        }
        variants.forEach(DeploymentChoice::requireValid);
        variants = Map.copyOf(variants);
    }

    public DeploymentChoice(String design, String configuration) {
        this(design, configuration, Map.of());
    }

    /** The choice these arguments give, none or {@code <design> <configuration> [<variant>=<value>…]}; empty otherwise. */
    public static Optional<DeploymentChoice> of(List<String> arguments, Group group) {
        return arguments.isEmpty() ? Optional.of(new DeploymentChoice(group.design(), FIRST_CONFIGURATION)) : given(arguments);
    }

    /** The choice of {@code <design> <configuration> [<variant>=<value>…]}, empty for anything else. */
    public static Optional<DeploymentChoice> given(List<String> arguments) {
        if (arguments.size() < POSITIONAL) {
            return Optional.empty();
        }
        Map<String, String> variants = new TreeMap<>();
        for (String assignment : arguments.subList(POSITIONAL, arguments.size())) {
            String[] parts = assignment.split(ASSIGNMENT, 2);
            if (parts.length != 2 || variants.put(parts[0], parts[1]) != null) {
                return Optional.empty();
            }
        }
        try {
            return Optional.of(new DeploymentChoice(arguments.get(0), arguments.get(1), variants));
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    private static void requireValid(String name, String value) {
        if (!VALID_VALUES.getOrDefault(name, anything -> false).test(value)) {
            throw new IllegalArgumentException("A variant is one of " + VARIANTS + " with a value it accepts: " + name + ASSIGNMENT + value);
        }
    }

    private static boolean positive(String value) {
        return inRange(value, 1, Integer.MAX_VALUE);
    }

    private static boolean inRange(String value, int min, int max) {
        try {
            int number = Integer.parseInt(value);
            return number >= min && number <= max;
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    /** The arguments that give this choice back, the variants in name order. */
    public List<String> arguments() {
        List<String> arguments = new ArrayList<>(List.of(design, configuration));
        new TreeMap<>(variants).forEach((name, value) -> arguments.add(name + ASSIGNMENT + value));
        return arguments;
    }
}
