package org.ulpgc.tarantino.devops.integrationtest.model.recovery;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** The design and the queue take a row runs with, {@code local} and {@code transactional} unless given (SPEC §4.2, §8.2). */
public record RecoverySettings(String design, String take) {

    public static final Set<String> DESIGNS = Set.of("local", "grid");
    public static final Set<String> TAKES = Set.of("transactional", "plain");
    public static final int WORKERS = 3;
    public static final int CONTROLS = 2;

    public RecoverySettings {
        if (!DESIGNS.contains(design) || !TAKES.contains(take)) {
            throw new IllegalArgumentException("A row runs in design local or grid with the take transactional or plain: " + design + " " + take);
        }
    }

    /** The experiment name of the row's run, {@code recovery-<nn>-<design>-<take>-r3}. */
    public String experiment(RecoveryRow row) {
        return "recovery-" + row.number() + "-" + design + "-" + take + "-r" + WORKERS;
    }

    public Map<String, String> variables() {
        return Map.of("TARANTINO_INDEX_DESIGN", design, "TARANTINO_QUEUE_TAKE", take);
    }

    public List<String> arguments() {
        return List.of(design, take);
    }
}
