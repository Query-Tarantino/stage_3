package org.ulpgc.tarantino.indexer.model.placement;

/** Bytes as the API reports sizes, in MiB with one decimal (SPEC §6.5 and §6.8). */
public final class Mebibytes {

    private static final double BYTES_PER_MEBIBYTE = 1024 * 1024;
    private static final double TENTHS = 10;

    private Mebibytes() {
    }

    public static double of(long bytes) {
        return Math.round(bytes / BYTES_PER_MEBIBYTE * TENTHS) / TENTHS;
    }
}
