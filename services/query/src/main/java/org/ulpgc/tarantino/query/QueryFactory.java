package org.ulpgc.tarantino.query;

import io.javalin.Javalin;
import org.ulpgc.tarantino.common.config.IndexDesign;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.operations.SnapshotLog;
import org.ulpgc.tarantino.common.operations.TaskLog;
import org.ulpgc.tarantino.common.startup.Connections;
import org.ulpgc.tarantino.common.startup.WorkerThreads;
import org.ulpgc.tarantino.common.terms.FileStopwordsLoader;
import org.ulpgc.tarantino.common.terms.Tokenizer;
import org.ulpgc.tarantino.query.adapters.grid.GridMetadataReader;
import org.ulpgc.tarantino.query.adapters.grid.GridPostingsReader;
import org.ulpgc.tarantino.query.adapters.grid.HazelcastGridHealth;
import org.ulpgc.tarantino.query.adapters.grid.HazelcastGridPlacementReader;
import org.ulpgc.tarantino.query.adapters.grid.HazelcastPartitionLosses;
import org.ulpgc.tarantino.query.adapters.http.SearchRoutes;
import org.ulpgc.tarantino.query.adapters.local.LocalMetadataReader;
import org.ulpgc.tarantino.query.adapters.local.LocalPostingsReader;
import org.ulpgc.tarantino.query.adapters.mongo.MongoBatchLoader;
import org.ulpgc.tarantino.query.adapters.mongo.MongoMetadataReader;
import org.ulpgc.tarantino.query.adapters.mongo.MongoPostingsReader;
import org.ulpgc.tarantino.query.adapters.mongo.MongoPublishedBatches;
import org.ulpgc.tarantino.query.commands.QueryRole;
import org.ulpgc.tarantino.query.commands.ReportPartitionLossCommand;
import org.ulpgc.tarantino.query.commands.SearchCommand;
import org.ulpgc.tarantino.query.commands.SnapshotRefresher;
import org.ulpgc.tarantino.query.model.QueryPlacement;
import org.ulpgc.tarantino.query.model.QueryPlacement.TermPlacement;
import org.ulpgc.tarantino.query.ports.GridHealth;
import org.ulpgc.tarantino.query.ports.GridPlacementReader;
import org.ulpgc.tarantino.query.ports.MetadataReader;
import org.ulpgc.tarantino.query.ports.PostingsReader;

import java.time.Clock;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Builds the {@code query} role and HTTP routes for either {@code local} or {@code grid} index design (SPEC §2.2, §7
 * and §11.1). Only this factory reads {@code TARANTINO_INDEX_DESIGN}.
 */
public final class QueryFactory {

    private QueryFactory() {
    }

    /** Builds the {@code query} role for {@code worker}, selecting adapters from {@code TARANTINO_INDEX_DESIGN}. */
    public static QueryRole role(TarantinoConfig config, Connections connections) {
        Tokenizer tokenizer = tokenizer(config);
        MongoPublishedBatches published = new MongoPublishedBatches(connections.database());
        SnapshotLog snapshotLog = new SnapshotLog(config.identity());
        if (config.indexDesign() == IndexDesign.GRID) {
            GridMetadataReader metadata = new GridMetadataReader(connections.hazelcast(), config.peerTimeout());
            GridHealth health = new HazelcastGridHealth(connections.hazelcast());
            SnapshotRefresher snapshots = new SnapshotRefresher(
                    published, metadata, null, health, snapshotLog, Clock.systemUTC());
            PostingsReader postings = new GridPostingsReader(
                    connections.hazelcast(), config.peerTimeout(), new TaskLog(config.identity()));
            GridPlacementReader placement = new HazelcastGridPlacementReader(connections.hazelcast());
            SearchCommand search = new SearchCommand(postings, metadata, tokenizer);
            return new QueryRole(config.identity(), IndexDesign.GRID, config.snapshot(), config.readyMaxLag(),
                    snapshots, search, metadata, listener -> connections.broker().announcements().listen(listener),
                    WorkerThreads::exitingIfItDies, placement);
        }
        MongoBatchLoader batchLoader = new MongoBatchLoader(connections.database());
        SnapshotRefresher snapshots = new SnapshotRefresher(
                published, new MongoMetadataReader(connections.database()), batchLoader,
                GridHealth.NONE, snapshotLog, Clock.systemUTC());
        PostingsReader postings = new LocalPostingsReader(
                snapshots::localCopy, config.identity(), new TaskLog(config.identity()));
        MetadataReader metadata = new LocalMetadataReader(snapshots::localCopy);
        SearchCommand search = new SearchCommand(postings, metadata, tokenizer);
        return new QueryRole(config.identity(), IndexDesign.LOCAL, config.snapshot(), config.readyMaxLag(),
                snapshots, search, metadata, listener -> connections.broker().announcements().listen(listener),
                WorkerThreads::exitingIfItDies);
    }

    /** Registers {@code /search}, {@code /books/{book_id}}, {@code /search/filters} and {@code /ready/query}. */
    public static Consumer<Javalin> routes(TarantinoConfig config, QueryRole role) {
        Tokenizer tokenizer = tokenizer(config);
        SearchRoutes routes = new SearchRoutes(role, tokenizer, config.corsOrigin());
        return routes::register;
    }

    /** Supplies the {@code query} role's snapshot-backed metrics for {@code GET /internal/placement} (SPEC §6.8). */
    public static Supplier<QueryPlacement> placement(QueryRole role) {
        return role::placement;
    }

    /** Looks up term partition ownership in design {@code grid} for {@code GET /internal/placement?term=} (SPEC §6.8). */
    public static Function<String, Optional<TermPlacement>> termPlacement(TarantinoConfig config, Connections connections) {
        if (config.indexDesign() != IndexDesign.GRID) {
            return term -> Optional.empty();
        }
        HazelcastGridPlacementReader reader = new HazelcastGridPlacementReader(connections.hazelcast());
        return reader::termPlacement;
    }

    /**
     * “Mark the index degraded” for a worker of design {@code grid}, with or without the role {@code query}, to run on
     * every beat (SPEC §5.1 and §11.3); nothing in design {@code local}.
     */
    public static Optional<Runnable> partitionLossReport(TarantinoConfig config, Connections connections) {
        if (config.indexDesign() != IndexDesign.GRID) {
            return Optional.empty();
        }
        ReportPartitionLossCommand report = new ReportPartitionLossCommand(new HazelcastPartitionLosses(connections.hazelcast()),
                new MongoPublishedBatches(connections.database()));
        return Optional.of(report::execute);
    }

    public static SnapshotRefresher snapshotRefresher(TarantinoConfig config, Connections connections) {
        return new SnapshotRefresher(new MongoPublishedBatches(connections.database()),
                new MongoMetadataReader(connections.database()), new SnapshotLog(config.identity()));
    }

    public static SearchRoutes searchRoutes(TarantinoConfig config, Connections connections, SnapshotRefresher snapshots) {
        Tokenizer tokenizer = tokenizer(config);
        MetadataReader metadata = new MongoMetadataReader(connections.database());
        SearchCommand search = new SearchCommand(new MongoPostingsReader(connections.database()), metadata, tokenizer);
        return new SearchRoutes(snapshots, search, metadata, tokenizer, config.corsOrigin());
    }

    private static Tokenizer tokenizer(TarantinoConfig config) {
        return new Tokenizer(new FileStopwordsLoader(config.workload().resolve("stopwords.txt")).stopwords());
    }
}
