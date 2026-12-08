package org.ulpgc.tarantino.crawler;

import io.javalin.Javalin;
import org.ulpgc.tarantino.common.config.CrashPoint;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.messaging.BookTasks;
import org.ulpgc.tarantino.common.messaging.Broker;
import org.ulpgc.tarantino.common.messaging.MessagingContracts;
import org.ulpgc.tarantino.common.mongo.BookStates;
import org.ulpgc.tarantino.common.mongo.WorkerRegistry;
import org.ulpgc.tarantino.common.operations.CrashPoints;
import org.ulpgc.tarantino.common.operations.Lease;
import org.ulpgc.tarantino.common.operations.LeaseHeartbeat;
import org.ulpgc.tarantino.common.operations.ReplicaLog;
import org.ulpgc.tarantino.common.operations.TransitionLog;
import org.ulpgc.tarantino.common.startup.Connections;
import org.ulpgc.tarantino.common.startup.WorkerThreads;
import org.ulpgc.tarantino.crawler.adapters.broker.BrokerDownloadQueue;
import org.ulpgc.tarantino.crawler.adapters.datalake.batch.BatchBasedDatalakeAdapter;
import org.ulpgc.tarantino.crawler.adapters.gutenberg.GutenbergHttpDownloader;
import org.ulpgc.tarantino.crawler.adapters.gutenberg.LocalMirrorDownloader;
import org.ulpgc.tarantino.crawler.adapters.http.DocumentRoutes;
import org.ulpgc.tarantino.crawler.adapters.http.HttpPeerDocuments;
import org.ulpgc.tarantino.crawler.adapters.http.IngestRoutes;
import org.ulpgc.tarantino.crawler.adapters.mongo.MongoBookClaims;
import org.ulpgc.tarantino.crawler.adapters.mongo.MongoDownloadedBooks;
import org.ulpgc.tarantino.crawler.adapters.mongo.MongoIngestRequests;
import org.ulpgc.tarantino.crawler.commands.CrawlerRole;
import org.ulpgc.tarantino.crawler.commands.DownloadBookCommand;
import org.ulpgc.tarantino.crawler.commands.DownloadWorker;
import org.ulpgc.tarantino.crawler.commands.IngestBookCommand;
import org.ulpgc.tarantino.crawler.commands.ReplicateDocumentCommand;
import org.ulpgc.tarantino.crawler.model.book.StoredDocuments;
import org.ulpgc.tarantino.crawler.ports.AliveWorkers;
import org.ulpgc.tarantino.crawler.ports.BookDownloader;
import org.ulpgc.tarantino.crawler.ports.DatalakeStorage;
import org.ulpgc.tarantino.crawler.ports.TaskQueue;

import java.time.Clock;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/** Builds the role, the download workers and the HTTP routes of {@code crawler} over its connections (SPEC §2.2). */
public final class CrawlerFactory {

    private CrawlerFactory() {
    }

    /** The role {@code crawler} (SPEC §13.3), whose download workers stop the process if anything escapes them (SPEC §2.4). */
    public static CrawlerRole role(TarantinoConfig config, Connections connections) {
        return new CrawlerRole(() -> downloadWorker(config, connections), config.parallelDownloads(), WorkerThreads::start);
    }

    /** One worker for one thread, with its own handles on {@code books-to-download} and {@code books-to-index} (SPEC §4.2). */
    private static DownloadWorker downloadWorker(TarantinoConfig config, Connections connections) {
        Broker broker = connections.broker();
        MongoBookClaims claims = new MongoBookClaims(connections.database(), config.lease(), config.maxAttempts(), config.workerId());
        Consumer<CrashPoint> crashPoints = new CrashPoints(config.crashAt())::hit;
        BookTasks downloads = broker.queue(MessagingContracts.BOOKS_TO_DOWNLOAD);
        BookTasks indexing = broker.queue(MessagingContracts.BOOKS_TO_INDEX);
        DownloadBookCommand download = downloadCommand(config, connections, claims, downloads::offer, indexing::offer, crashPoints);
        return new DownloadWorker(new BrokerDownloadQueue(downloads), download, crashPoints);
    }

    private static DownloadBookCommand downloadCommand(TarantinoConfig config, Connections connections, MongoBookClaims claims,
                                                       TaskQueue downloads, TaskQueue indexing, Consumer<CrashPoint> crashPoints) {
        Function<BooleanSupplier, Lease> heartbeats = renewal -> LeaseHeartbeat.start(config.heartbeat(), renewal);
        ReplicateDocumentCommand replicate = replicateCommand(config, aliveWorkers(config, connections));
        return new DownloadBookCommand(claims, ingestCommand(config), replicate, downloads, indexing, new TransitionLog(config.identity()),
                Clock.systemUTC(), crashPoints, heartbeats);
    }

    private static ReplicateDocumentCommand replicateCommand(TarantinoConfig config, AliveWorkers workers) {
        return new ReplicateDocumentCommand(config.node(), config.documentReplicas(), workers, new HttpPeerDocuments(config.peerTimeout()),
                new ReplicaLog(config.identity()));
    }

    private static AliveWorkers aliveWorkers(TarantinoConfig config, Connections connections) {
        WorkerRegistry registry = new WorkerRegistry(connections.database());
        return () -> registry.alive(config.workerTimeout());
    }

    /**
     * The routes, built before the broker connects (SPEC §2.4): the queue is only looked up when {@code POST /ingest} uses
     * it, so until the broker answers that request is a {@code 503} instead of the crawler dying at startup. The documents
     * of this node (SPEC §6.8) are served whatever the roles of the worker, because other nodes copy and read them.
     */
    public static Consumer<Javalin> routes(TarantinoConfig config, Connections connections) {
        Consumer<Javalin> ingest = new IngestRoutes(new BookStates(connections.database())::state,
                new MongoIngestRequests(connections.database()), new MongoDownloadedBooks(connections.database()),
                downloadQueueOnEachUse(connections), new TransitionLog(config.identity()), Clock.systemUTC())::register;
        AliveWorkers workers = aliveWorkers(config, connections);
        return ingest.andThen(new DocumentRoutes(datalake(config), config.node(), workers, replicateCommand(config, workers))::register);
    }

    private static TaskQueue downloadQueueOnEachUse(Connections connections) {
        Broker broker = connections.broker();
        return task -> broker.offer(MessagingContracts.BOOKS_TO_DOWNLOAD, task);
    }

    public static IngestBookCommand ingestCommand(TarantinoConfig config) {
        return new IngestBookCommand(downloader(config), datalake(config));
    }

    public static BookDownloader downloader(TarantinoConfig config) {
        return config.mirror().<BookDownloader>map(LocalMirrorDownloader::new).orElseGet(GutenbergHttpDownloader::new);
    }

    /** The books of this node's datalake and their bytes, read on each call, for {@code GET /internal/placement} (SPEC §6.8). */
    public static Supplier<StoredDocuments> storedDocuments(TarantinoConfig config) {
        return new BatchBasedDatalakeAdapter(config.datalake())::stored;
    }

    public static DatalakeStorage datalake(TarantinoConfig config) {
        return new BatchBasedDatalakeAdapter(config.datalake());
    }
}
