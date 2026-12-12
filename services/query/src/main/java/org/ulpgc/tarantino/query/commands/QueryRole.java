package org.ulpgc.tarantino.query.commands;

import org.ulpgc.tarantino.common.config.IndexDesign;
import org.ulpgc.tarantino.common.model.BatchPublished;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.roles.Role;
import org.ulpgc.tarantino.common.roles.RoleNames;
import org.ulpgc.tarantino.common.roles.RoleState;
import org.ulpgc.tarantino.query.model.BookDetails;
import org.ulpgc.tarantino.query.model.IndexUnavailableException;
import org.ulpgc.tarantino.query.model.LocalIndexCopy;
import org.ulpgc.tarantino.query.model.QueryNotReadyException;
import org.ulpgc.tarantino.query.model.QueryPlacement;
import org.ulpgc.tarantino.query.model.ReadinessStatus;
import org.ulpgc.tarantino.query.model.SearchContext;
import org.ulpgc.tarantino.query.model.SearchOutcome;
import org.ulpgc.tarantino.query.model.SearchQuery;
import org.ulpgc.tarantino.query.model.Snapshot;
import org.ulpgc.tarantino.query.ports.GridPlacementReader;
import org.ulpgc.tarantino.query.ports.MetadataReader;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * The role {@code query} (SPEC §7, §12.2 and §13.3): {@code start()} launches the single snapshot refresh thread and
 * stays {@code STARTING} until the first index state is set, then becomes {@code ACTIVE}. {@code stop()} fails
 * readiness at once, stops the refresh thread and releases the index state and local copy before becoming
 * {@code STOPPED}.
 */
public class QueryRole implements Role {

    private static final String SNAPSHOT_THREAD = "snapshot";
    private static final String STOPPER_THREAD = "query-stop";
    private static final long STOP_WAIT_SECONDS = 5L;

    private final WorkerIdentity identity;
    private final IndexDesign design;
    private final Duration snapshotInterval;
    private final Duration readyMaxLag;
    private final SnapshotRefresher snapshots;
    private final SearchCommand search;
    private final MetadataReader metadata;
    private final Consumer<Consumer<BatchPublished>> subscribeAnnouncements;
    private final UnaryOperator<Runnable> wrapTask;
    private final GridPlacementReader gridPlacement;
    private boolean subscribed;
    private volatile RoleState state = RoleState.STOPPED;
    private volatile ScheduledExecutorService scheduler;

    public QueryRole(
            WorkerIdentity identity,
            IndexDesign design,
            Duration snapshotInterval,
            Duration readyMaxLag,
            SnapshotRefresher snapshots,
            SearchCommand search,
            MetadataReader metadata,
            Consumer<Consumer<BatchPublished>> subscribeAnnouncements) {
        this(identity, design, snapshotInterval, readyMaxLag, snapshots, search, metadata,
                subscribeAnnouncements, UnaryOperator.identity(), GridPlacementReader.NONE);
    }

    public QueryRole(
            WorkerIdentity identity,
            IndexDesign design,
            Duration snapshotInterval,
            Duration readyMaxLag,
            SnapshotRefresher snapshots,
            SearchCommand search,
            MetadataReader metadata,
            Consumer<Consumer<BatchPublished>> subscribeAnnouncements,
            UnaryOperator<Runnable> wrapTask) {
        this(identity, design, snapshotInterval, readyMaxLag, snapshots, search, metadata,
                subscribeAnnouncements, wrapTask, GridPlacementReader.NONE);
    }

    public QueryRole(
            WorkerIdentity identity,
            IndexDesign design,
            Duration snapshotInterval,
            Duration readyMaxLag,
            SnapshotRefresher snapshots,
            SearchCommand search,
            MetadataReader metadata,
            Consumer<Consumer<BatchPublished>> subscribeAnnouncements,
            UnaryOperator<Runnable> wrapTask,
            GridPlacementReader gridPlacement) {
        this.identity = identity;
        this.design = design;
        this.snapshotInterval = snapshotInterval;
        this.readyMaxLag = readyMaxLag;
        this.snapshots = snapshots;
        this.search = search;
        this.metadata = metadata;
        this.subscribeAnnouncements = subscribeAnnouncements;
        this.wrapTask = wrapTask;
        this.gridPlacement = gridPlacement == null ? GridPlacementReader.NONE : gridPlacement;
    }

    @Override
    public String name() {
        return RoleNames.QUERY;
    }

    @Override
    public synchronized void start() {
        if (state != RoleState.STOPPED) {
            return;
        }
        snapshots.clear();
        state = RoleState.STARTING;
        ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().name(SNAPSHOT_THREAD).daemon(true).factory());
        scheduler = executor;
        try {
            subscribeOnce();
            executor.scheduleWithFixedDelay(
                    wrapTask.apply(this::refreshTick), 0L, snapshotInterval.toMillis(), TimeUnit.MILLISECONDS);
        } catch (RuntimeException | Error failed) {
            executor.shutdownNow();
            scheduler = null;
            state = RoleState.STOPPED;
            throw failed;
        }
    }

    @Override
    public synchronized void stop() {
        if (state != RoleState.STARTING && state != RoleState.ACTIVE) {
            return;
        }
        state = RoleState.STOPPING;
        ScheduledExecutorService executor = scheduler;
        scheduler = null;
        if (executor == null) {
            snapshots.clear();
            snapshots.closeResources();
            metadata.close();
            state = RoleState.STOPPED;
            return;
        }
        executor.shutdownNow();
        Thread.ofPlatform().name(STOPPER_THREAD).daemon(true).start(() -> finishStop(executor));
    }

    @Override
    public RoleState state() {
        return state;
    }

    public WorkerIdentity identity() {
        return identity;
    }

    /**
     * Snapshot-backed metrics of this worker's {@code query} role for {@code GET /internal/placement} (SPEC §6.8):
     * returns {@link QueryPlacement#EMPTY} while the role is not {@code ACTIVE} or has no loaded state yet.
     */
    public QueryPlacement placement() {
        if (state != RoleState.ACTIVE) {
            return QueryPlacement.EMPTY;
        }
        SnapshotRefresher.LoadedState loaded = snapshots.currentState().orElse(null);
        if (loaded == null) {
            return QueryPlacement.EMPTY;
        }
        Snapshot snapshot = loaded.snapshot();
        if (design == IndexDesign.LOCAL) {
            LocalIndexCopy copy = loaded.localCopy();
            QueryPlacement.LocalCounts local = copy == null ? null : copy.placementCounts(snapshot);
            return new QueryPlacement(snapshot.indexVersion(), local, null);
        }
        return new QueryPlacement(snapshot.indexVersion(), null, gridPlacement.publishedCounts(snapshot));
    }

    /**
     * Partition ownership of {@code term} in design {@code grid} for {@code GET /internal/placement?term=}
     * (SPEC §6.8), or empty in design {@code local} or when {@code term} is blank.
     */
    public Optional<QueryPlacement.TermPlacement> termPlacement(String term) {
        if (design != IndexDesign.GRID || term == null || term.isBlank()) {
            return Optional.empty();
        }
        return gridPlacement.termPlacement(term);
    }

    /** Evaluates the four readiness conditions of SPEC §12.2 for {@code GET /ready/query} (SPEC §6.8). */
    public ReadinessStatus readiness() {
        List<String> reasons = new ArrayList<>();
        if (state != RoleState.ACTIVE) {
            reasons.add(ReadinessStatus.ROLE_NOT_ACTIVE);
        }
        Snapshot snapshot = snapshots.current().orElse(null);
        if (!snapshots.hasStateForLastGeneration()) {
            reasons.add(ReadinessStatus.LOADING);
        }
        long lag = snapshots.lagSeconds();
        if (lag > readyMaxLag.toSeconds()) {
            reasons.add(ReadinessStatus.LAGGING);
        }
        if (snapshots.isGridNotJoined()) {
            reasons.add(ReadinessStatus.GRID_NOT_JOINED);
        }
        if (snapshots.isGridDegraded()) {
            reasons.add(ReadinessStatus.GRID_DEGRADED);
        }
        return new ReadinessStatus(
                reasons.isEmpty(),
                identity.workerId(),
                identity.node(),
                design.variableValue(),
                snapshot == null ? null : snapshot.generation(),
                snapshot == null ? null : snapshot.indexVersion(),
                snapshot == null ? 0 : snapshot.bookCount(),
                lag,
                reasons);
    }

    public SearchOutcome search(SearchQuery query, SearchContext context) {
        SnapshotRefresher.LoadedState loaded = requireServeableState();
        return search.pinned(loaded.loadedCopy()).execute(loaded.snapshot(), query, context, identity.workerId());
    }

    public BookLookup book(int bookId) {
        SnapshotRefresher.LoadedState loaded = requireServeableState();
        Snapshot snapshot = loaded.snapshot();
        if (!snapshot.bookIds().contains(bookId)) {
            return new BookLookup(snapshot.indexVersion(), Optional.empty());
        }
        MetadataReader reader = loaded.loadedCopy().map(metadata::pinned).orElse(metadata);
        Optional<BookDetails> details = reader.bookDetails(snapshot.generation(), bookId);
        if (details.isEmpty()) {
            throw new IndexUnavailableException("metadata for book " + bookId + " is missing from the index");
        }
        return new BookLookup(snapshot.indexVersion(), details);
    }

    public Snapshot requireServeableSnapshot() {
        return requireServeableState().snapshot();
    }

    private SnapshotRefresher.LoadedState requireServeableState() {
        if (state != RoleState.ACTIVE) {
            throw new QueryNotReadyException("role query is not active");
        }
        if (snapshots.isGridNotJoined()) {
            throw new QueryNotReadyException("grid member is not joined to the cluster");
        }
        if (snapshots.isGridDegraded()) {
            throw new QueryNotReadyException("grid index is degraded");
        }
        return snapshots.currentState().orElseThrow(() -> new QueryNotReadyException("query has no index state yet"));
    }

    /** Result of a book lookup together with the snapshot version it was evaluated against. */
    public record BookLookup(String indexVersion, Optional<BookDetails> book) {
    }

    private void subscribeOnce() {
        if (!subscribed) {
            subscribeAnnouncements.accept(this::onBatchPublished);
            subscribed = true;
        }
    }

    private void onBatchPublished(BatchPublished batch) {
        if (state != RoleState.STARTING && state != RoleState.ACTIVE) {
            return;
        }
        ScheduledExecutorService executor = scheduler;
        if (executor == null || executor.isShutdown()) {
            return;
        }
        snapshots.noticePublished(batch);
        try {
            executor.execute(wrapTask.apply(this::refreshTick));
        } catch (RejectedExecutionException stopping) {
            return;
        }
    }

    private void refreshTick() {
        if (state != RoleState.STARTING && state != RoleState.ACTIVE) {
            return;
        }
        snapshots.refreshOrKeep();
        promoteIfLoaded();
    }

    private synchronized void promoteIfLoaded() {
        if (state == RoleState.STARTING && snapshots.current().isPresent()) {
            state = RoleState.ACTIVE;
        }
    }

    private void finishStop(ScheduledExecutorService executor) {
        try {
            while (!executor.isTerminated()) {
                if (!executor.awaitTermination(STOP_WAIT_SECONDS, TimeUnit.SECONDS)) {
                    executor.shutdownNow();
                }
            }
        } catch (InterruptedException interrupted) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        } finally {
            markStopped();
        }
    }

    private synchronized void markStopped() {
        if (state == RoleState.STOPPING) {
            snapshots.clear();
            snapshots.closeResources();
            metadata.close();
            state = RoleState.STOPPED;
        }
    }
}
