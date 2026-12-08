package org.ulpgc.tarantino.common.grid;

/** The names of design {@code grid} in Hazelcast (SPEC §4.2): the two maps of each generation and the executor. */
public final class GridContracts {

    public static final String EXECUTOR = "tarantino-query";

    static final String POSTINGS_PREFIX = "postings-g";
    static final String METADATA_PREFIX = "metadata-g";
    static final String EVERY_GENERATION = "*";

    private static final String GENERATION_MARK = "-g";

    private GridContracts() {
    }

    /** {@code postings-g<generation>}: {@link PostingKey} → {@link PostingSegment}. */
    public static String postings(int generation) {
        return POSTINGS_PREFIX + generation;
    }

    /** {@code metadata-g<generation>}: {@code book_id} → {@link GridBookMetadata}. */
    public static String metadata(int generation) {
        return METADATA_PREFIX + generation;
    }

    /** The generation of a map of either kind, such as the one a partition-lost event names. */
    public static int generation(String mapName) {
        return Integer.parseInt(mapName.substring(mapName.lastIndexOf(GENERATION_MARK) + GENERATION_MARK.length()));
    }

    /** The configuration name that matches the postings maps of every generation. */
    public static String everyPostingsMap() {
        return POSTINGS_PREFIX + EVERY_GENERATION;
    }

    /** The configuration name that matches the metadata maps of every generation. */
    public static String everyMetadataMap() {
        return METADATA_PREFIX + EVERY_GENERATION;
    }
}
