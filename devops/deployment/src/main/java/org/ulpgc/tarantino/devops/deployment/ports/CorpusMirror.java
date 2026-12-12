package org.ulpgc.tarantino.devops.deployment.ports;

import java.util.List;
import java.util.function.Consumer;

/** This computer's corpus mirror, {@code TARANTINO_HOME/mirror}, against {@code workload/corpus.sha256} (SPEC §2.4 and §14.4). */
public interface CorpusMirror {

    /** What does not match: empty when every listed book has its SHA-256 and no other book is there. */
    List<String> problems();

    /** Replaces the mirror with the books of the corpus image; its exit code. */
    int fill(Consumer<String> lines);
}
