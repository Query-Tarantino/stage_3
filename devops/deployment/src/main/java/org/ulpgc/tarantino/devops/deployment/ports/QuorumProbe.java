package org.ulpgc.tarantino.devops.deployment.ports;

import java.util.List;

/** What a node waits for before starting the processes that need the group's MongoDB and Consul (SPEC §2.4 and §14.3). */
public interface QuorumProbe {

    boolean answers(String host, int port);

    boolean consulHasLeader(List<String> servers);

    boolean mongoHasPrimary(String uri);
}
