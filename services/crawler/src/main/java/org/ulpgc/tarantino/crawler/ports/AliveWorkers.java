package org.ulpgc.tarantino.crawler.ports;

import org.ulpgc.tarantino.common.model.WorkerAddress;

import java.util.List;

/** The workers of the registry that are alive now, ordered by {@code worker_id} (SPEC §4.3). */
@FunctionalInterface
public interface AliveWorkers {

    List<WorkerAddress> alive();
}
