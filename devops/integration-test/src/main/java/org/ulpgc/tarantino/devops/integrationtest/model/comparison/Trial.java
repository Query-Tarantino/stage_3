package org.ulpgc.tarantino.devops.integrationtest.model.comparison;

import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * One trial of block {@code comparison} (SPEC §9): its name, the design and configuration it deploys, whether it has
 * search phases, and the variants it deploys with.
 */
public record Trial(String name, String design, String configuration, boolean searches, Map<String, String> variants) {

    public Trial {
        variants = Map.copyOf(new TreeMap<>(variants));
    }

    /** This trial in one repetition: its name ends with {@code -rep-<repetition>}. */
    public Trial inRepetition(int repetition) {
        return new Trial(name + "-rep-" + repetition, design, configuration, searches, variants);
    }

    /** As {@code describe_trial} printed it in the plan and before each trial. */
    public String describe() {
        StringBuilder description = new StringBuilder(name + ": design " + design + " at " + configuration);
        if (!variants.isEmpty()) {
            description.append(" with ").append(new TreeMap<>(variants).entrySet().stream()
                    .map(variant -> variant.getKey() + "=" + variant.getValue()).collect(Collectors.joining(" ")));
        }
        if (!searches) {
            description.append(", without search phases");
        }
        return description.toString();
    }
}
