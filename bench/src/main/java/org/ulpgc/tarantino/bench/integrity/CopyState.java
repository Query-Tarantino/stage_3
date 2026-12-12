package org.ulpgc.tarantino.bench.integrity;

/** One node's copy of a document, as SPEC §8.5 classifies it. */
public enum CopyState {

    /** The node served a copy with the expected digest. */
    OK,

    /** The node served a copy with another digest. */
    CORRUPT,

    /** The node answered {@code 404}: it holds no copy. */
    ABSENT,

    /** The node has no alive worker, or none answered {@code 200} or {@code 404} in time. */
    UNREACHABLE
}
