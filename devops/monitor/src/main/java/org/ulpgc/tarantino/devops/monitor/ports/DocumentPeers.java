package org.ulpgc.tarantino.devops.monitor.ports;

import org.ulpgc.tarantino.devops.monitor.model.library.CopyAnswer;

import java.util.Map;
import java.util.List;

/** The group's alive workers by node and their {@code GET /internal/documents/{book_id}} (SPEC §4.6 and §6.8). */
public interface DocumentPeers {

    /** The alive workers’ {@code host:port} endpoints for each node that has one. */
    Map<String, List<String>> aliveWorkers();

    CopyAnswer copy(String worker, int bookId);
}
