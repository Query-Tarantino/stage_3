package org.ulpgc.tarantino.devops.integrationtest.model.recovery;

import java.time.Duration;

/** The waits of the recovery rows, the same as their scripts' (SPEC §8.2). */
public record RecoveryTimings(Duration crashExit, Duration pauseLongerThanLease, Duration takeover, Duration mongoDown,
                              Duration beforeKill, Duration poll) {

    public static final RecoveryTimings SCRIPTS = new RecoveryTimings(Duration.ofSeconds(120), Duration.ofSeconds(10),
            Duration.ofSeconds(60), Duration.ofSeconds(10), Duration.ofSeconds(20), Duration.ofSeconds(1));
}
