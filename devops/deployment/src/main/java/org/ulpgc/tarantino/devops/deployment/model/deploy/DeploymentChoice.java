package org.ulpgc.tarantino.devops.deployment.model.deploy;

import org.ulpgc.tarantino.devops.deployment.model.group.Group;

import java.util.List;
import java.util.Optional;

/** The design and configuration a seat comes up in: the ones {@code deployment.deploy} gives, or the group's design and {@code W4} (SPEC §14.7). */
public record DeploymentChoice(String design, String configuration) {

    public static final String FIRST_CONFIGURATION = "W4";

    public DeploymentChoice {
        if (!Group.DESIGNS.contains(design)) {
            throw new IllegalArgumentException("A design is local or grid: " + design);
        }
    }

    /** The choice these arguments give, none or {@code <design> <configuration>}; empty for any other count. */
    public static Optional<DeploymentChoice> of(List<String> arguments, Group group) {
        return switch (arguments.size()) {
            case 0 -> Optional.of(new DeploymentChoice(group.design(), FIRST_CONFIGURATION));
            case 2 -> Optional.of(new DeploymentChoice(arguments.get(0), arguments.get(1)));
            default -> Optional.empty();
        };
    }
}
