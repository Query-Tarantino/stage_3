package org.ulpgc.tarantino.worker;

import io.javalin.Javalin;
import org.ulpgc.tarantino.common.mongo.IndexState;
import org.ulpgc.tarantino.common.grid.GridEventLog;
import org.ulpgc.tarantino.common.datalake.FileDatalakeTemporaries;
import org.ulpgc.tarantino.common.datalake.CleanDatalakeCommand;
import org.ulpgc.tarantino.common.config.IndexDesign;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.hazelcast.EmbeddedMember;
import org.ulpgc.tarantino.common.hazelcast.HazelcastMembers;
import org.ulpgc.tarantino.common.model.WorkerRegistration;
import org.ulpgc.tarantino.common.mongo.MongoDatabases;
import org.ulpgc.tarantino.common.mongo.MongoIndexes;
import org.ulpgc.tarantino.common.mongo.WorkerRegistry;
import org.ulpgc.tarantino.common.operations.RoleLog;
import org.ulpgc.tarantino.common.roles.Role;
import org.ulpgc.tarantino.common.roles.RoleNames;
import org.ulpgc.tarantino.common.startup.Connections;
import org.ulpgc.tarantino.common.startup.Startup;
import org.ulpgc.tarantino.common.startup.WorkerThreads;
import org.ulpgc.tarantino.crawler.CrawlerFactory;
import org.ulpgc.tarantino.indexer.IndexerFactory;
import org.ulpgc.tarantino.query.QueryFactory;
import org.ulpgc.tarantino.query.commands.QueryRole;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * One {@code worker} process (SPEC §2.2 and §13): its embedded Hazelcast member, the HTTP routes of every role, its
 * registration in {@code workers} and in Consul, and the roles its assignment names, which the thread {@code assignment}
 * starts and stops while the process runs.
 */
public final class Worker implements AutoCloseable {

    private static final Logger LOGGER = LoggerFactory.getLogger(Worker.class);
    private static final String ASSIGNMENT_THREAD = "assignment";
    private static final String UNKNOWN_COMMIT = "-";
    private static final int JAVALIN_MAX_THREADS = 250;
    private static final int BATCH_LOOPS = 1;

    private final EmbeddedMember member;
    private final Javalin app;
    private final Optional<ConsulRegistration> consul;
    private final Map<String, Role> roles;
    private final AssignmentLoop assignment;
    private final ScheduledExecutorService assignmentThread;
    private final Duration stopWithin;
    private final ScheduledExecutorService maintenance;

    private Worker(EmbeddedMember member, Javalin app, Optional<ConsulRegistration> consul, Map<String, Role> roles,
                   AssignmentLoop assignment, ScheduledExecutorService assignmentThread, Duration stopWithin, ScheduledExecutorService maintenance) {
        this.member = member;
        this.app = app;
        this.consul = consul;
        this.roles = roles;
        this.assignment = assignment;
        this.assignmentThread = assignmentThread;
        this.stopWithin = stopWithin;
        this.maintenance = maintenance;
    }

    /**
     * Starts the member in the background, opens the HTTP port, waits for MongoDB and Hazelcast, registers the worker,
     * registers its two services in Consul when {@code TARANTINO_CONSUL} is set (SPEC §12.1) and starts the thread
     * {@code assignment}, whose first beat starts the roles it is assigned: those of an earlier assignment if it
     * registered before, and otherwise those of {@code TARANTINO_ROLES} (SPEC §2.4 and §13.2).
     */
    public static Worker start(TarantinoConfig config) {
        EmbeddedMember member = HazelcastMembers.start(config);
        Connections connections = new Connections(config.mongoUri(), MongoDatabases.database(config.mongoUri()), member.broker(),
                member::instance);
        QueryRole query = QueryFactory.role(config, connections);
        PlacementRoutes placement = new PlacementRoutes(config.identity(), config.indexDesign().variableValue(),
                IndexerFactory.gridStorage(config, connections), CrawlerFactory.storedDocuments(config),
                QueryFactory.placement(query), QueryFactory.termPlacement(config, connections), Runtime.getRuntime());
        Javalin app = Startup.start(config, connections, List.of(),
                CrawlerFactory.routes(config, connections)
                        .andThen(IndexerFactory.routes(config, connections))
                        .andThen(QueryFactory.routes(config, query))
                        .andThen(placement::register));
        Startup.retry("create the book state indexes", () -> MongoIndexes.ensureStateIndexes(connections.database()));
        Map<String, Role> roles = Map.of(RoleNames.CRAWLER, CrawlerFactory.role(config, connections),
                RoleNames.INDEXER, IndexerFactory.role(config, connections),
                RoleNames.QUERY, query);
        WorkerRegistry registry = new WorkerRegistry(connections.database());
        WorkerRegistration registration = registration(config);
        Startup.retry("register the worker", () -> registry.register(registration));
        Optional<ConsulRegistration> consul = ConsulRegistration.of(config);
        consul.ifPresent(ConsulRegistration::register);
        AssignmentLoop assignment = new AssignmentLoop(registry, registration, roles, new RoleLog(config.identity()));
        var maintenance = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("worker-maintenance").daemon(true).factory());
        var cleanup = new CleanDatalakeCommand(
                new FileDatalakeTemporaries(config.datalake(), config.tmpMaxAge(), Clock.systemUTC()));
        maintenance.scheduleWithFixedDelay(cleanup::execute, 0, config.cleanup().toMillis(), TimeUnit.MILLISECONDS);
        consul.ifPresent(registrationInConsul -> maintenance.scheduleWithFixedDelay(registrationInConsul::restoreMissing,
                0, config.check().toMillis(), TimeUnit.MILLISECONDS));
        if (config.indexDesign() == IndexDesign.GRID) {
            maintenance.scheduleWithFixedDelay(() -> reportPartitionLoss(member, connections), 0,
                    config.workerHeartbeat().toMillis(), TimeUnit.MILLISECONDS);
        }
        return new Worker(member, app, consul, roles, assignment, beating(config, assignment), config.lease(), maintenance);
    }

    /**
     * Deregisters its services from Consul, so the gateways stop sending it requests (SPEC §12.1), stops assigning, so no
     * beat starts a role again, and stops the roles, waiting at most {@code TARANTINO_LEASE_SECONDS} for them. A last beat
     * on the thread {@code assignment} reports them stopped and writes their lines, and that thread ends; then the port
     * closes and the member leaves the cluster.
     */
    private static void reportPartitionLoss(EmbeddedMember member, Connections connections) {
        try {
            var instance = member.instance();
            if (!GridEventLog.hasLostGenerations(instance)) return;
            var index = new IndexState(connections.database());
            var current = index.current();
            GridEventLog.discardOlderLosses(instance, current.generation());
            if (!current.degraded() && GridEventLog.lostGeneration(instance, current.generation())) {
                index.markDegraded(current.generation());
            }
        } catch (RuntimeException unavailable) {
            LOGGER.warn("Could not report grid partition loss: {}", unavailable.getMessage());
        }
    }

    @Override
    public void close() {
        maintenance.shutdownNow();
        consul.ifPresent(ConsulRegistration::deregister);
        assignment.stopAssigning();
        RoleStops.stopAll(roles.values(), stopWithin);
        lastBeat();
        app.stop();
        member.shutdown();
    }

    private void lastBeat() {
        try {
            assignmentThread.submit(assignment).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            LOGGER.warn("The last beat of the worker failed: {}", e.getMessage());
        } finally {
            endAssignmentThread();
        }
    }

    private void endAssignmentThread() {
        assignmentThread.shutdownNow();
        try {
            if (!assignmentThread.awaitTermination(stopWithin.toMillis(), TimeUnit.MILLISECONDS)) {
                LOGGER.warn("The thread {} did not end within {} s", ASSIGNMENT_THREAD, stopWithin.toSeconds());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static WorkerRegistration registration(TarantinoConfig config) {
        Map<String, Integer> threads = Map.of(WorkerRegistration.HTTP_THREADS, config.httpThreads().orElse(JAVALIN_MAX_THREADS),
                WorkerRegistration.DOWNLOAD_THREADS, config.parallelDownloads(), WorkerRegistration.INDEX_THREADS, BATCH_LOOPS);
        return new WorkerRegistration(config.identity(), config.advertisedHost(), config.port(), config.indexDesign().variableValue(),
                threads, UNKNOWN_COMMIT, config.roles());
    }

    /** A beat of the assignment loop at once and then every {@code TARANTINO_WORKER_HEARTBEAT_SECONDS}, on its own thread. */
    private static ScheduledExecutorService beating(TarantinoConfig config, AssignmentLoop assignment) {
        ScheduledExecutorService thread = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name(ASSIGNMENT_THREAD).factory());
        thread.scheduleWithFixedDelay(WorkerThreads.exitingIfItDies(assignment), 0, config.workerHeartbeat().toMillis(), TimeUnit.MILLISECONDS);
        return thread;
    }
}
