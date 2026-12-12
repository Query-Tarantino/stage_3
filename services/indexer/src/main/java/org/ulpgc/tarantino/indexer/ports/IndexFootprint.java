package org.ulpgc.tarantino.indexer.ports;

import java.util.OptionalLong;

/** What the index of a generation takes, in bytes, for {@code index_size_mb} (SPEC §6.5). */
public interface IndexFootprint {

    /** Empty when part of the index did not report its size in time. */
    OptionalLong bytes(int generation);
}
