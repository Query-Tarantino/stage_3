package org.ulpgc.tarantino.frontend;

import org.ulpgc.tarantino.devops.core.adapters.DistributionRoot;
import org.ulpgc.tarantino.devops.core.adapters.EnvFiles;
import org.ulpgc.tarantino.devops.core.adapters.FileJobStore;
import org.ulpgc.tarantino.devops.core.adapters.SystemProcessRunner;
import org.ulpgc.tarantino.devops.core.commands.JobRunner;
import org.ulpgc.tarantino.devops.core.commands.OperationCatalog;
import org.ulpgc.tarantino.devops.core.ports.JobStore;
import org.ulpgc.tarantino.devops.core.ports.ProcessRunner;
import org.ulpgc.tarantino.devops.deployment.adapters.DockerProcessCli;
import org.ulpgc.tarantino.devops.deployment.adapters.JavaHostFacts;
import org.ulpgc.tarantino.devops.deployment.adapters.operations.PrerequisitesOperation;
import org.ulpgc.tarantino.devops.deployment.commands.CheckPrerequisites;
import org.ulpgc.tarantino.devops.deployment.model.Requirements;
import org.ulpgc.tarantino.frontend.adapters.PeerPortProbe;
import org.ulpgc.tarantino.frontend.model.DesktopSettings;

import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;

/** Wires the desktop service by its constructors (SPEC §3 and §14.2). */
public final class DesktopFactory {

    private static final String WORKER_HEAP = "TARANTINO_WORKER_HEAP";

    private final DesktopSettings settings;
    private final Path distribution = DistributionRoot.current();
    private final ProcessRunner processes = new SystemProcessRunner();
    private final JobStore jobStore;
    private final CheckPrerequisites prerequisites;
    private final OperationCatalog catalog;
    private final BooleanSupplier peerPort;

    public DesktopFactory(DesktopSettings settings) {
        this.settings = settings;
        this.peerPort = new PeerPortProbe(settings.peerPort());
        this.jobStore = new FileJobStore(settings.home());
        this.prerequisites = new CheckPrerequisites(new DockerProcessCli(processes, settings.home()),
                new JavaHostFacts(settings.home(), settings.lanAddress()), requirements());
        this.catalog = new OperationCatalog(List.of(new PrerequisitesOperation(prerequisites, peerPort)));
    }

    public DesktopSettings settings() {
        return settings;
    }

    public ProcessRunner processes() {
        return processes;
    }

    public OperationCatalog catalog() {
        return catalog;
    }

    public JobStore jobStore() {
        return jobStore;
    }

    public JobRunner jobRunner() {
        return new JobRunner(catalog, jobStore, Clock.systemUTC());
    }

    public CheckPrerequisites prerequisites() {
        return prerequisites;
    }

    public BooleanSupplier peerPort() {
        return peerPort;
    }

    private Requirements requirements() {
        String heap = EnvFiles.read(distribution.resolve("cluster").resolve("resources.env")).get(WORKER_HEAP);
        return Requirements.forWorkerHeap(gibibytes(heap) * Requirements.GIB, settings.peerPort());
    }

    private static long gibibytes(String heap) {
        String value = heap.toLowerCase(Locale.ROOT);
        if (!value.matches("[0-9]+g")) {
            throw new IllegalArgumentException(WORKER_HEAP + " must be whole GiB, as 3g: " + heap);
        }
        return Long.parseLong(value.substring(0, value.length() - 1));
    }
}
