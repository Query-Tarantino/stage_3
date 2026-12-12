package org.ulpgc.tarantino.devops.monitor.model.library;

/** No copy of a downloaded book could be read; the message names each node tried and why (SPEC §14.6). */
public final class UnreadableBookException extends RuntimeException {

    public UnreadableBookException(String detail) {
        super(detail);
    }
}
