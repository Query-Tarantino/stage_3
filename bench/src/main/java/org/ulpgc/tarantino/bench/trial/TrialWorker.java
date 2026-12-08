package org.ulpgc.tarantino.bench.trial;

import java.net.URI;

/** An alive worker of {@code GET /control/workers}, asked at its own address, and whether the role {@code query} is active in it. */
record TrialWorker(String workerId, boolean query, URI address) {
}
