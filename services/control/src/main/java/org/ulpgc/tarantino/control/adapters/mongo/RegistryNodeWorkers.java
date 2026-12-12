package org.ulpgc.tarantino.control.adapters.mongo;

import org.ulpgc.tarantino.common.model.WorkerAddress;
import org.ulpgc.tarantino.common.mongo.WorkerRegistry;
import org.ulpgc.tarantino.control.ports.NodeWorkers;

import java.time.Duration;
import java.util.List;

/**
 * The nodes not gone and the alive workers from the registry's heartbeats (SPEC §4.3), with
 * {@code TARANTINO_REPAIR_SECONDS} and {@code TARANTINO_WORKER_TIMEOUT_SECONDS} against {@code $$NOW}.
 */
public class RegistryNodeWorkers implements NodeWorkers {

    private final WorkerRegistry registry;
    private final Duration repair;
    private final Duration workerTimeout;

    public RegistryNodeWorkers(WorkerRegistry registry, Duration repair, Duration workerTimeout) {
        this.registry = registry;
        this.repair = repair;
        this.workerTimeout = workerTimeout;
    }

    @Override
    public List<String> nodesNotGone() {
        return nodesBeatingWithin(repair);
    }

    @Override
    public List<String> aliveNodes() {
        return nodesBeatingWithin(workerTimeout);
    }

    @Override
    public List<WorkerAddress> aliveWorkers() {
        return registry.alive(workerTimeout);
    }

    private List<String> nodesBeatingWithin(Duration timeout) {
        return registry.alive(timeout).stream().map(WorkerAddress::node).distinct().sorted().toList();
    }
}
