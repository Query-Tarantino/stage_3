package org.ulpgc.tarantino.bench.trial;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.recovery.Pause;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

/**
 * {@code bench ready <operational url> <timeout seconds>}: waits for step 3 of a trial of block {@code comparison}
 * (SPEC §9) through the operational port of a gateway, as {@code http://10.0.0.11:8081}, and exits 0 once it holds or 1
 * if it did not within the timeout.
 */
public final class ReadyTool {

    static final int READY = 0;
    static final int NOT_READY = 1;
    static final int WRONG_USAGE = 2;

    private static final Logger LOGGER = LoggerFactory.getLogger(ReadyTool.class);
    private static final int ARGUMENTS = 2;

    private ReadyTool() {
    }

    public static int run(List<String> args) {
        if (args.size() != ARGUMENTS || !args.get(1).matches("[1-9][0-9]*")) {
            LOGGER.error("Usage: bench ready <operational url> <timeout seconds>");
            return WRONG_USAGE;
        }
        return run(new HttpReadyCluster(URI.create(args.getFirst())), Duration.ofSeconds(Long.parseLong(args.get(1))),
                Clock.systemUTC(), Pause.ofThread());
    }

    static int run(ReadyCluster cluster, Duration timeout, Clock clock, Pause pause) {
        return new ReadyWait(cluster, clock, pause).readyWithin(timeout) ? READY : NOT_READY;
    }
}
