package org.ulpgc.tarantino.common.grid;

import java.util.Arrays;
import java.util.Objects;

/**
 * The books of one batch that contain a term, ascending, and each {@code tf} at the same position (SPEC §4.2): a
 * {@code postings_g<n>} document without its key.
 */
public record PostingSegment(int[] bookIds, int[] tfs) {

    public PostingSegment {
        if (bookIds.length != tfs.length) {
            throw new IllegalArgumentException("A segment needs one tf per book, not " + tfs.length + " for " + bookIds.length);
        }
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof PostingSegment segment && Arrays.equals(bookIds, segment.bookIds) && Arrays.equals(tfs, segment.tfs);
    }

    @Override
    public int hashCode() {
        return Objects.hash(Arrays.hashCode(bookIds), Arrays.hashCode(tfs));
    }

    @Override
    public String toString() {
        return "PostingSegment[bookIds=" + Arrays.toString(bookIds) + ", tfs=" + Arrays.toString(tfs) + "]";
    }
}
