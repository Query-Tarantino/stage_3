package org.ulpgc.tarantino.devops.deployment.adapters;

import org.ulpgc.tarantino.devops.core.adapters.AtomicFiles;
import org.ulpgc.tarantino.devops.deployment.model.group.HostedRegistry;
import org.ulpgc.tarantino.devops.deployment.ports.RegistryStore;

import java.nio.file.Path;
import java.util.Optional;

/** {@code TARANTINO_HOME/group.json}, written atomically (SPEC §14.3). */
public final class FileRegistryStore implements RegistryStore {

    private final Path file;

    public FileRegistryStore(Path home) {
        this.file = home.resolve("group.json");
    }

    @Override
    public Optional<HostedRegistry> load() {
        return AtomicFiles.readJson(file, HostedRegistry.class);
    }

    @Override
    public void save(HostedRegistry registry) {
        AtomicFiles.writeJson(file, registry);
    }
}
