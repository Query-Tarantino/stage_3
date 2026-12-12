package org.ulpgc.tarantino.bench.copies;

import java.util.OptionalDouble;

/** What every member of the replica set stores of the index: {@code index_size_mb} in design {@code local} (SPEC §6.5). */
@FunctionalInterface
interface IndexStore {

    /** Empty in design {@code grid}, whose index MongoDB does not hold. */
    OptionalDouble mebibytes();
}
