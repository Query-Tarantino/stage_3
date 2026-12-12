package org.ulpgc.tarantino.control.commands;

import java.util.List;

/** How many nodes SPEC §4.6 asks a book to be on: {@code min(TARANTINO_DOCUMENT_REPLICAS, nodes)}. */
final class CopiesAsked {

    private CopiesAsked() {
    }

    static int on(int documentReplicas, List<String> nodes) {
        return Math.min(documentReplicas, nodes.size());
    }
}
