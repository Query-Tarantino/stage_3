package org.ulpgc.tarantino.devops.monitor.model.library;

/** What one node answered for a copy: the text, {@code 404}, or no answer within the peer timeout (SPEC §4.6). */
public sealed interface CopyAnswer {

    record Found(String header, String body) implements CopyAnswer {
    }

    record Missing() implements CopyAnswer {
    }

    record Silent(String reason) implements CopyAnswer {
    }
}
