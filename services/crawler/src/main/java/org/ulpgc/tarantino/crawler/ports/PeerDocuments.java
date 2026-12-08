package org.ulpgc.tarantino.crawler.ports;

import org.ulpgc.tarantino.common.model.WorkerAddress;
import org.ulpgc.tarantino.crawler.model.book.BookText;
import org.ulpgc.tarantino.crawler.model.book.NodeCopy;

import java.util.Optional;

/** Sends a copy of a document to a worker of another node (SPEC §4.6). */
public interface PeerDocuments {

    /** The copy the target acknowledged with {@code 201}, or empty for any other answer or none in time. */
    Optional<NodeCopy> send(WorkerAddress target, BookText document);
}
