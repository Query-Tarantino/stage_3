package org.ulpgc.tarantino.indexer;

import io.javalin.Javalin;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.messaging.Broker;
import org.ulpgc.tarantino.common.messaging.MessagingContracts;
import org.ulpgc.tarantino.common.mongo.BookStates;
import org.ulpgc.tarantino.common.mongo.IndexState;
import org.ulpgc.tarantino.common.mongo.WorkerRegistry;
import org.ulpgc.tarantino.common.operations.CrashPoints;
import org.ulpgc.tarantino.common.operations.LeaseHeartbeat;
import org.ulpgc.tarantino.common.operations.TransitionLog;
import org.ulpgc.tarantino.common.startup.Connections;
import org.ulpgc.tarantino.common.startup.WorkerThreads;
import org.ulpgc.tarantino.common.terms.FileStopwordsLoader;
import org.ulpgc.tarantino.common.terms.Tokenizer;
import org.ulpgc.tarantino.indexer.adapters.broker.BrokerIndexQueue;
import org.ulpgc.tarantino.indexer.adapters.datalake.batch.BatchBasedDatalakeReader;
import org.ulpgc.tarantino.indexer.adapters.grid.GridFootprint;
import org.ulpgc.tarantino.indexer.adapters.grid.GridIndexWriter;
import org.ulpgc.tarantino.indexer.adapters.grid.MemberGridStorage;
import org.ulpgc.tarantino.indexer.adapters.documents.HttpPeerDocuments;
import org.ulpgc.tarantino.indexer.adapters.documents.NodeDocumentReader;
import org.ulpgc.tarantino.indexer.adapters.http.BookRoutes;
import org.ulpgc.tarantino.indexer.adapters.http.IndexRoutes;
import org.ulpgc.tarantino.indexer.adapters.mongo.MongoBatchStore;
import org.ulpgc.tarantino.indexer.adapters.mongo.MongoFootprint;
import org.ulpgc.tarantino.indexer.adapters.mongo.MongoIndexStatus;
import org.ulpgc.tarantino.indexer.adapters.mongo.MongoIndexWriter;
import org.ulpgc.tarantino.indexer.adapters.mongo.MongoRebuilds;
import org.ulpgc.tarantino.indexer.adapters.mongo.MongoStoredDocuments;
import org.ulpgc.tarantino.indexer.commands.BatchCollector;
import org.ulpgc.tarantino.indexer.commands.BookReader;
import org.ulpgc.tarantino.indexer.commands.IndexBatchCommand;
import org.ulpgc.tarantino.indexer.commands.IndexWorker;
import org.ulpgc.tarantino.indexer.commands.IndexerRole;
import org.ulpgc.tarantino.indexer.model.placement.GridStorage;
import org.ulpgc.tarantino.indexer.ports.BooksToIndex;
import org.ulpgc.tarantino.indexer.ports.IndexFootprint;
import org.ulpgc.tarantino.indexer.ports.IndexWriter;
import org.ulpgc.tarantino.indexer.ports.sources.DatalakeReader;

import java.time.Clock;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Builds the index worker and the HTTP routes of {@code indexer} over its connections (SPEC §2.2). It is the only place
 * in the module that reads {@code TARANTINO_INDEX_DESIGN}: the design is the index writer (SPEC §11.1), what
 * {@code index_size_mb} adds up (SPEC §6.5) and whether {@code GET /internal/placement} has a grid part (SPEC §6.8).
 */
public final class IndexerFactory {

    private static final String BATCH_LOOP_THREAD = "index-batches";

    private IndexerFactory() {
    }

    /**
     * The role {@code indexer}: its batch command is built once, reading {@code stopwords.txt} when the worker starts, and
     * each start gives a new batch loop, with its own handle on {@code books-to-index}, on the thread
     * {@value #BATCH_LOOP_THREAD} (SPEC §2.4 and §13.3). The HTTP client that reads books from other nodes is built with
     * it and lives as long as the worker, not as one life of the role.
     */
    public static IndexerRole role(TarantinoConfig config, Connections connections) {
        IndexBatchCommand index = indexCommand(config, connections);
        return new IndexerRole(() -> indexWorker(config, connections.broker(), index), loop -> WorkerThreads.start(BATCH_LOOP_THREAD, loop));
    }

    private static IndexWorker indexWorker(TarantinoConfig config, Broker broker, IndexBatchCommand index) {
        BatchCollector collector = new BatchCollector(new BrokerIndexQueue(broker.queue(MessagingContracts.BOOKS_TO_INDEX)),
                config.indexBatch(), config.batchTimeout(), Clock.systemUTC());
        return new IndexWorker(collector, index::execute);
    }

    /** The batch command, whose batches are owned by this worker and announced on {@code published-batches} (SPEC §4.2 and §5.1). */
    private static IndexBatchCommand indexCommand(TarantinoConfig config, Connections connections) {
        MongoBatchStore batches = new MongoBatchStore(connections.database(), config.lease(), config.workerId());
        return new IndexBatchCommand(batches, new BookReader(documentReader(config, connections), tokenizer(config)),
                indexWriter(config, connections), connections.broker().announcements()::publish, new TransitionLog(config.identity()),
                new CrashPoints(config.crashAt()), renewal -> LeaseHeartbeat.start(config.heartbeat(), renewal));
    }

    /** Design {@code local} writes to MongoDB, and {@code grid} to the maps through the worker's member (SPEC §11.1). */
    private static IndexWriter indexWriter(TarantinoConfig config, Connections connections) {
        return switch (config.indexDesign()) {
            case LOCAL -> new MongoIndexWriter(connections.database());
            case GRID -> new GridIndexWriter(connections.hazelcast());
        };
    }

    /**
     * The routes of {@code indexer} that any worker answers, whatever roles it runs (SPEC §6.1, §6.2 and §6.5). It takes the
     * worker's configuration, as {@code CrawlerFactory.routes} does, because what {@code GET /index/status} reports depends
     * on the design (SPEC §6.5).
     */
    public static Consumer<Javalin> routes(TarantinoConfig config, Connections connections) {
        MongoIndexStatus status = new MongoIndexStatus(connections.database(), config.indexDesign().variableValue(),
                footprint(config, connections));
        IndexRoutes index = new IndexRoutes(new MongoRebuilds(connections.database()), status);
        BookRoutes books = new BookRoutes(new BookStates(connections.database())::state, booksToIndex(connections), Clock.systemUTC());
        return app -> {
            index.register(app);
            books.register(app);
        };
    }

    /** What {@code index_size_mb} adds up in each design (SPEC §6.5). */
    private static IndexFootprint footprint(TarantinoConfig config, Connections connections) {
        return switch (config.indexDesign()) {
            case LOCAL -> MongoFootprint.ofLocalIndex(connections.database());
            case GRID -> new GridFootprint(connections.hazelcast(), config.peerTimeout(), MongoFootprint.ofBatches(connections.database()));
        };
    }

    /**
     * The grid part of {@code GET /internal/placement} (SPEC §6.8): what this worker's member holds of the current
     * generation, read on each call, in design {@code grid}, and nothing in design {@code local}.
     */
    public static Supplier<Optional<GridStorage>> gridStorage(TarantinoConfig config, Connections connections) {
        return switch (config.indexDesign()) {
            case LOCAL -> Optional::empty;
            case GRID -> {
                MemberGridStorage storage = new MemberGridStorage(connections.hazelcast());
                IndexState indexState = new IndexState(connections.database());
                yield () -> Optional.of(storage.read(indexState.currentGeneration()));
            }
        };
    }

    private static BooksToIndex booksToIndex(Connections connections) {
        Broker broker = connections.broker();
        return task -> broker.offer(MessagingContracts.BOOKS_TO_INDEX, task);
    }

    /** Each book from this node or from another alive one that holds it (SPEC §4.6). */
    private static DatalakeReader documentReader(TarantinoConfig config, Connections connections) {
        WorkerRegistry registry = new WorkerRegistry(connections.database());
        return new NodeDocumentReader(config.node(), new BatchBasedDatalakeReader(config.datalake()),
                new MongoStoredDocuments(connections.database()), () -> registry.alive(config.workerTimeout()),
                new HttpPeerDocuments(config.peerTimeout()), Clock.systemUTC(), config.workerTimeout());
    }

    private static Tokenizer tokenizer(TarantinoConfig config) {
        return new Tokenizer(new FileStopwordsLoader(config.workload().resolve("stopwords.txt")).stopwords());
    }
}
