package org.ulpgc.tarantino.devops.deployment.adapters;

import org.ulpgc.tarantino.devops.core.adapters.AtomicFiles;
import org.ulpgc.tarantino.devops.deployment.model.group.MachineIdentity;
import org.ulpgc.tarantino.devops.deployment.model.group.Membership;
import org.ulpgc.tarantino.devops.deployment.ports.MachineStore;

import java.nio.file.Path;
import java.util.Optional;

/** {@code TARANTINO_HOME/machine.json} and {@code membership.json}, written atomically (SPEC §14.3). */
public final class FileMachineStore implements MachineStore {

    private final Path identityFile;
    private final Path membershipFile;

    public FileMachineStore(Path home) {
        this.identityFile = home.resolve("machine.json");
        this.membershipFile = home.resolve("membership.json");
    }

    @Override
    public synchronized MachineIdentity identity() {
        return AtomicFiles.readJson(identityFile, MachineIdentity.class).orElseGet(this::created);
    }

    @Override
    public Optional<Membership> membership() {
        return AtomicFiles.readJson(membershipFile, Membership.class);
    }

    @Override
    public void save(Membership membership) {
        AtomicFiles.writeJson(membershipFile, membership);
    }

    private MachineIdentity created() {
        MachineIdentity identity = MachineIdentity.create();
        AtomicFiles.writeJson(identityFile, identity);
        return identity;
    }
}
