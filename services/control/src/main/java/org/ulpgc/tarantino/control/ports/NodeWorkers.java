package org.ulpgc.tarantino.control.ports;

import org.ulpgc.tarantino.common.model.WorkerAddress;

import java.util.List;

/** The nodes and workers of the registry the repair works with (SPEC §4.3 and step 8 of §5.3). */
public interface NodeWorkers {

    /** The nodes with a worker that wrote a heartbeat within {@code TARANTINO_REPAIR_SECONDS}: those not gone. */
    List<String> nodesNotGone();

    /** The nodes with an alive worker: the alive nodes of SPEC §4.3. */
    List<String> aliveNodes();

    /** The workers alive within {@code TARANTINO_WORKER_TIMEOUT_SECONDS}, the ones that can answer a request. */
    List<WorkerAddress> aliveWorkers();
}
