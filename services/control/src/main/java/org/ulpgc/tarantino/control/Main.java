package org.ulpgc.tarantino.control;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.config.TarantinoService;
import org.ulpgc.tarantino.common.mongo.MongoIndexes;
import org.ulpgc.tarantino.common.operations.LeaderLog;
import org.ulpgc.tarantino.common.startup.Connections;
import org.ulpgc.tarantino.common.startup.Startup;
import org.ulpgc.tarantino.common.startup.WorkerThreads;
import org.ulpgc.tarantino.control.adapters.consul.ConsulControlRegistration;
import org.ulpgc.tarantino.control.adapters.http.ControlStatusRoutes;
import org.ulpgc.tarantino.control.adapters.http.WorkerRoutes;
import org.ulpgc.tarantino.control.commands.CleanDatalakeCommand;
import org.ulpgc.tarantino.control.commands.LeaderPassCommand;
import org.ulpgc.tarantino.control.commands.LeadershipCommand;
import org.ulpgc.tarantino.control.commands.ReconcileCommand;
import org.ulpgc.tarantino.control.model.Leadership;
import org.ulpgc.tarantino.control.ports.LeaderLease;

import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Starts {@code control} (SPEC §2.2, §2.4 and §5.3): its HTTP routes, the status and the workers (SPEC §6.5), the
 * leader lease on the thread {@code leadership}, and on the thread {@code reconciliation} the leader's seeding and
 * reconciliation and the datalake cleanup; and, with {@code TARANTINO_CONSUL}, its service {@code tarantino-control}
 * (SPEC §12.1).
 */
public class Main {

    private static final Logger LOGGER = LoggerFactory.getLogger(Main.class);
    private static final String LEADERSHIP_THREAD = "leadership";
    private static final String RECONCILIATION_THREAD = "reconciliation";
    private static final String CONSUL_THREAD = "consul-deregistration";

    public static void main(String[] args) {
        TarantinoConfig config = TarantinoConfig.fromEnvironment(TarantinoService.CONTROL);
        Connections connections = Connections.open(config);
        LeaderLease lease = ControlFactory.leaderLease(config, connections);
        ReconcileCommand reconcile = ControlFactory.reconcileCommand(config, connections, lease::held);
        ControlStatusRoutes status = ControlFactory.statusRoutes(config, connections, reconcile);
        WorkerRoutes workers = ControlFactory.workerRoutes(config, connections);
        Startup.start(config, connections, List.of(), app -> {
            status.register(app);
            workers.register(app);
        });
        ConsulControlRegistration.of(config).ifPresent(Main::registerUntilStopped);
        Startup.retry("create the book state indexes", () -> MongoIndexes.ensureStateIndexes(connections.database()));
        Startup.retry("create the leader lease", lease::create);
        List<Integer> candidates = ControlFactory.candidates(config);
        Leadership leadership = new Leadership();
        LeaderPassCommand pass = new LeaderPassCommand(leadership, lease::held, () -> seed(config, connections, candidates), reconcile);
        ScheduledExecutorService reconciliation = scheduleOnOneThread(config, pass, ControlFactory.cleanDatalakeCommand(config));
        beatOnItsOwnThread(config, new LeadershipCommand(lease, leadership, new LeaderLog(config.controlIdentity()),
                () -> reconciliation.execute(WorkerThreads.exitingIfItDies(pass::execute))));
    }

    /**
     * The leader's pass and the datalake cleanup, the first ones at once and then every TARANTINO_RECONCILE_SECONDS and
     * every TARANTINO_CLEANUP_SECONDS (SPEC §4.6 and §5.3), on one thread so they never overlap. A take-over adds a pass
     * of its own to the same thread.
     */
    private static ScheduledExecutorService scheduleOnOneThread(TarantinoConfig config, LeaderPassCommand pass,
                                                                CleanDatalakeCommand cleanDatalake) {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name(RECONCILIATION_THREAD).factory());
        scheduler.scheduleWithFixedDelay(WorkerThreads.exitingIfItDies(pass::execute), 0, config.reconcile().toMillis(),
                TimeUnit.MILLISECONDS);
        scheduler.scheduleWithFixedDelay(WorkerThreads.exitingIfItDies(cleanDatalake::execute), 0, config.cleanup().toMillis(),
                TimeUnit.MILLISECONDS);
        return scheduler;
    }

    /** “Take or renew the leadership” at once and then every TARANTINO_LEADER_HEARTBEAT_SECONDS (SPEC §5.3). */
    private static void beatOnItsOwnThread(TarantinoConfig config, LeadershipCommand leadership) {
        ScheduledExecutorService beats = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name(LEADERSHIP_THREAD).factory());
        beats.scheduleWithFixedDelay(WorkerThreads.exitingIfItDies(leadership::execute), 0, config.leaderHeartbeat().toMillis(),
                TimeUnit.MILLISECONDS);
    }

    /** Registers {@code tarantino-control} and deregisters it when the process stops in order (SPEC §12.1). */
    private static void registerUntilStopped(ConsulControlRegistration consul) {
        consul.register();
        Runtime.getRuntime().addShutdownHook(Thread.ofPlatform().name(CONSUL_THREAD).unstarted(consul::deregister));
    }

    private static void seed(TarantinoConfig config, Connections connections, List<Integer> candidates) {
        int created = ControlFactory.seedCommand(config, connections).execute(candidates);
        LOGGER.info("Seeded {} new books of {} candidates", created, candidates.size());
    }
}
