package org.ulpgc.tarantino.common.operations;

import java.util.Locale;

/**
 * One {@code TermPostingsTask} as the worker that submitted it saw it, for its {@code term-postings-rpc} line (SPEC
 * §4.8): {@code targetOwner} is the owner of the term's partition before submitting, or null if unknown, and
 * {@code owner} the worker that ran it, which only counts when {@code status} is {@link Status#OK}.
 */
public record TermPostingsCall(String requestId, String term, Status status, String targetOwner, String owner,
                               long roundtripMicros) {

    /** How the submitted task ended, written in lowercase. */
    public enum Status {
        OK, TIMEOUT, MEMBER_LEFT, ERROR;

        String value() {
            return name().toLowerCase(Locale.ROOT);
        }
    }
}
