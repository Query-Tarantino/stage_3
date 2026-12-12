package org.ulpgc.tarantino.control.ports;

/** The maps of an old generation, which step 6.3 of the reconciliation destroys in design {@code grid} (SPEC §5.3). */
@FunctionalInterface
public interface GenerationMaps {

    /** What design {@code local} destroys: nothing, because its index lives only in the collections. */
    GenerationMaps NONE = generation -> {
    };

    /** Destroys {@code metadata-g<k>} and {@code postings-g<k>} on every member. */
    void destroy(int generation);
}
