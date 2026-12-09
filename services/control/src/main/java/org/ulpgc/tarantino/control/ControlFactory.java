package org.ulpgc.tarantino.control;

import org.ulpgc.tarantino.common.config.IndexDesign;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.datalake.Placement;
import org.ulpgc.tarantino.common.messaging.MessagingContracts;
import org.ulpgc.tarantino.common.mongo.BookStates;
import org.ulpgc.tarantino.common.mongo.WorkerRegistry;
import org.ulpgc.tarantino.common.operations.TransitionLog;
import org.ulpgc.tarantino.common.startup.Connections;
import org.ulpgc.tarantino.control.adapters.LocalMirror;
import org.ulpgc.tarantino.control.adapters.broker.BrokerQueueSizes;
import org.ulpgc.tarantino.control.adapters.broker.BrokerTaskQueue;
import org.ulpgc.tarantino.control.adapters.datalake.FileDatalakeTemporaries;
import org.ulpgc.tarantino.control.adapters.grid.HazelcastGenerationMaps;
import org.ulpgc.tarantino.control.adapters.http.ControlStatusRoutes;
import org.ulpgc.tarantino.control.adapters.http.HttpDocumentReplicator;
import org.ulpgc.tarantino.control.adapters.http.WorkerRoutes;
import org.ulpgc.tarantino.control.adapters.mongo.MongoAbandonedBatches;
import org.ulpgc.tarantino.control.adapters.mongo.MongoBatchLeases;
import org.ulpgc.tarantino.control.adapters.mongo.MongoDocumentCopies;
import org.ulpgc.tarantino.control.adapters.mongo.MongoDownloadLeases;
import org.ulpgc.tarantino.control.adapters.mongo.MongoIndexingBooks;
import org.ulpgc.tarantino.control.adapters.mongo.MongoLeaderLease;
import org.ulpgc.tarantino.control.adapters.mongo.MongoLostMessages;
import org.ulpgc.tarantino.control.adapters.mongo.MongoOldGenerations;
import org.ulpgc.tarantino.control.adapters.mongo.MongoOutdatedBooks;
import org.ulpgc.tarantino.control.adapters.mongo.MongoRebuilds;
import org.ulpgc.tarantino.control.adapters.mongo.MongoStatusCounts;
import org.ulpgc.tarantino.control.adapters.mongo.MongoWorkers;
import org.ulpgc.tarantino.control.adapters.mongo.RegistryNodeWorkers;
import org.ulpgc.tarantino.control.commands.AbandonExpiredBatchesCommand;
import org.ulpgc.tarantino.control.commands.CleanDatalakeCommand;
import org.ulpgc.tarantino.control.commands.ControlStatusCommand;
import org.ulpgc.tarantino.control.commands.CountUnderReplicatedCommand;
import org.ulpgc.tarantino.control.commands.DeleteAbandonedPostingsCommand;
import org.ulpgc.tarantino.control.commands.DropOldGenerationsCommand;
import org.ulpgc.tarantino.control.commands.RebuildDegradedIndexCommand;
import org.ulpgc.tarantino.control.commands.ReconcileCommand;
import org.ulpgc.tarantino.control.commands.ReindexOutdatedBooksCommand;
import org.ulpgc.tarantino.control.commands.ReleaseExpiredDownloadsCommand;
import org.ulpgc.tarantino.control.commands.RepairDocumentsCommand;
import org.ulpgc.tarantino.control.commands.RequeueLostMessagesCommand;
import org.ulpgc.tarantino.control.commands.ResolveIndexingBooksCommand;
import org.ulpgc.tarantino.control.commands.SeedCommand;
import org.ulpgc.tarantino.control.commands.SwitchGenerationCommand;
import org.ulpgc.tarantino.control.ports.DownloadQueue;
import org.ulpgc.tarantino.control.ports.GenerationMaps;
import org.ulpgc.tarantino.control.ports.IndexQueue;
import org.ulpgc.tarantino.control.ports.LeaderLease;
import org.ulpgc.tarantino.control.ports.NodeWorkers;
import org.ulpgc.tarantino.control.ports.QueueSizes;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

/**
 * Builds the commands of {@code control}, the seeding, the reconciliation and the datalake cleanup, over its Mongo
 * connection and the Hazelcast queues (SPEC §2.2 and §5.3).
 */
public final class ControlFactory {

    /** The {@code TARANTINO_CANDIDATES} value that seeds nothing (SPEC §4.7). */
    public static final String NO_CANDIDATES = "none";

    private ControlFactory() {
    }

    public static SeedCommand seedCommand(TarantinoConfig config, Connections connections) {
        return new SeedCommand(new BookStates(connections.database())::create, downloadQueue(connections),
                transitionLog(config), Clock.systemUTC());
    }

    /** The leader lease of SPEC §5.3, held as {@code control-<node>}. */
    public static LeaderLease leaderLease(TarantinoConfig config, Connections connections) {
        return new MongoLeaderLease(connections.database(), config.controlIdentity().workerId(), config.leaderLease());
    }

    /** The steps of the reconciliation in the order of SPEC §5.3, each run only while {@code leading} holds. */
    public static ReconcileCommand reconcileCommand(TarantinoConfig config, Connections connections, BooleanSupplier leading) {
        Stream<Runnable> everyDesign = Stream.of(releaseExpiredDownloads(config, connections)::execute,
                abandonExpiredBatches(config, connections)::execute,
                resolveIndexingBooks(config, connections)::execute,
                requeueLostMessages(config, connections)::execute,
                deleteAbandonedPostings(config, connections)::execute,
                reindexOutdatedBooks(config, connections)::execute,
                switchGeneration(connections)::execute,
                dropOldGenerations(config, connections)::execute);
        Stream<Runnable> upToStep7 = Stream.concat(everyDesign, gridOnly(config, connections));
        List<Runnable> steps = Stream.concat(upToStep7, Stream.<Runnable>of(repairDocuments(config, connections)::execute)).toList();
        return new ReconcileCommand(steps, leading, Clock.systemUTC());
    }

    /** The datalake cleanup of SPEC §4.6, with the clock of the container, which is the host's. */
    public static CleanDatalakeCommand cleanDatalakeCommand(TarantinoConfig config) {
        return new CleanDatalakeCommand(new FileDatalakeTemporaries(config.datalake(), config.tmpMaxAge(), Clock.systemUTC()));
    }

    public static ControlStatusRoutes statusRoutes(TarantinoConfig config, Connections connections, ReconcileCommand reconcile) {
        CountUnderReplicatedCommand underReplicated = new CountUnderReplicatedCommand(new MongoDocumentCopies(connections.database()),
                nodeWorkers(config, connections), config.documentReplicas());
        return new ControlStatusRoutes(new ControlStatusCommand(new MongoStatusCounts(connections.database(), config.workerTimeout()),
                queueSizes(connections), config.indexDesign().variableValue(), underReplicated::execute, reconcile::lastReconciliation));
    }

    private static NodeWorkers nodeWorkers(TarantinoConfig config, Connections connections) {
        return new RegistryNodeWorkers(new WorkerRegistry(connections.database()), config.repair(), config.workerTimeout());
    }

    /** The list of workers and their assignment (SPEC §6.5), with alive by {@code TARANTINO_WORKER_TIMEOUT_SECONDS}. */
    public static WorkerRoutes workerRoutes(TarantinoConfig config, Connections connections) {
        return new WorkerRoutes(new MongoWorkers(connections.database(), config.workerTimeout()));
    }

    /** The books to seed (SPEC §4.7): none, every book of the local mirror, or the ids of a workload file in its order. */
    public static List<Integer> candidates(TarantinoConfig config) {
        if (NO_CANDIDATES.equals(config.candidates())) {
            return List.of();
        }
        if (TarantinoConfig.MIRROR_CANDIDATES.equals(config.candidates())) {
            return new LocalMirror(config.mirror().orElseThrow()).bookIds();
        }
        return ids(config.workload().resolve(config.candidates()));
    }

    private static ReleaseExpiredDownloadsCommand releaseExpiredDownloads(TarantinoConfig config, Connections connections) {
        return new ReleaseExpiredDownloadsCommand(new MongoDownloadLeases(connections.database(), config.maxAttempts()),
                downloadQueue(connections), transitionLog(config), Clock.systemUTC());
    }

    private static AbandonExpiredBatchesCommand abandonExpiredBatches(TarantinoConfig config, Connections connections) {
        return new AbandonExpiredBatchesCommand(new MongoBatchLeases(connections.database()), transitionLog(config));
    }

    private static ResolveIndexingBooksCommand resolveIndexingBooks(TarantinoConfig config, Connections connections) {
        return new ResolveIndexingBooksCommand(new MongoIndexingBooks(connections.database()), indexQueue(connections),
                transitionLog(config), Clock.systemUTC());
    }

    private static RequeueLostMessagesCommand requeueLostMessages(TarantinoConfig config, Connections connections) {
        return new RequeueLostMessagesCommand(queueSizes(connections),
                new MongoLostMessages(connections.database(), config.requeue()), downloadQueue(connections),
                indexQueue(connections), transitionLog(config), Clock.systemUTC(), config.requeue());
    }

    private static DeleteAbandonedPostingsCommand deleteAbandonedPostings(TarantinoConfig config, Connections connections) {
        return new DeleteAbandonedPostingsCommand(new MongoAbandonedBatches(connections.database(), config.gc()));
    }

    private static ReindexOutdatedBooksCommand reindexOutdatedBooks(TarantinoConfig config, Connections connections) {
        return new ReindexOutdatedBooksCommand(new MongoOutdatedBooks(connections.database()), indexQueue(connections),
                transitionLog(config), Clock.systemUTC());
    }

    private static SwitchGenerationCommand switchGeneration(Connections connections) {
        return new SwitchGenerationCommand(new MongoRebuilds(connections.database()));
    }

    /** Step 7 of SPEC §5.3, which only design {@code grid} has: a degraded index is rebuilt from the documents. */
    private static RepairDocumentsCommand repairDocuments(TarantinoConfig config, Connections connections) {
        return new RepairDocumentsCommand(new MongoDocumentCopies(connections.database()), nodeWorkers(config, connections),
                new HttpDocumentReplicator(HttpClient.newHttpClient(), config.peerTimeout()), Placement::order,
                config.documentReplicas(), Clock.systemUTC(), config.reconcile());
    }

    private static Stream<Runnable> gridOnly(TarantinoConfig config, Connections connections) {
        if (config.indexDesign() != IndexDesign.GRID) {
            return Stream.empty();
        }
        return Stream.of(new RebuildDegradedIndexCommand(new MongoRebuilds(connections.database()))::execute);
    }

    private static DropOldGenerationsCommand dropOldGenerations(TarantinoConfig config, Connections connections) {
        return new DropOldGenerationsCommand(new MongoOldGenerations(connections.database(), config.gc()),
                generationMaps(config, connections));
    }

    private static GenerationMaps generationMaps(TarantinoConfig config, Connections connections) {
        return config.indexDesign() == IndexDesign.GRID ? new HazelcastGenerationMaps(connections.hazelcast()) : GenerationMaps.NONE;
    }

    private static TransitionLog transitionLog(TarantinoConfig config) {
        return new TransitionLog(config.controlIdentity());
    }

    private static QueueSizes queueSizes(Connections connections) {
        return new BrokerQueueSizes(connections.broker());
    }

    private static DownloadQueue downloadQueue(Connections connections) {
        return new BrokerTaskQueue(connections.broker(), MessagingContracts.BOOKS_TO_DOWNLOAD);
    }

    private static IndexQueue indexQueue(Connections connections) {
        return new BrokerTaskQueue(connections.broker(), MessagingContracts.BOOKS_TO_INDEX);
    }

    private static List<Integer> ids(Path file) {
        try {
            return Files.readAllLines(file).stream()
                    .map(String::strip)
                    .filter(line -> !line.isEmpty())
                    .map(Integer::valueOf)
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
