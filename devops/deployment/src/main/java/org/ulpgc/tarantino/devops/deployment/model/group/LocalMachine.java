package org.ulpgc.tarantino.devops.deployment.model.group;

import java.time.Instant;

/** This computer as its group sees it: its identity, its name and the LAN address its peers reach (SPEC §14.3). */
public record LocalMachine(MachineIdentity identity, String hostname, String address, int peerPort) {

    public LocalMachine(MachineIdentity identity, String hostname, String address) {
        this(identity, hostname, address, 0);
    }

    public String machineId() {
        return identity.machineId();
    }

    public String key() {
        return identity.machineKey();
    }

    public Member asMember(Instant now) {
        return Member.joined(identity.machineId(), hostname, address, now).atPeerPort(peerPort);
    }
}
