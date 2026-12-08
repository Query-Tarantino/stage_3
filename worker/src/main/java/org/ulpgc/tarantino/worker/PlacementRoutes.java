package org.ulpgc.tarantino.worker;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.javalin.Javalin;
import io.javalin.http.Context;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.crawler.model.book.StoredDocuments;
import org.ulpgc.tarantino.indexer.model.placement.GridStorage;
import org.ulpgc.tarantino.indexer.model.placement.Mebibytes;
import org.ulpgc.tarantino.query.model.QueryPlacement;
import org.ulpgc.tarantino.query.model.QueryPlacement.GridPublishedCounts;
import org.ulpgc.tarantino.query.model.QueryPlacement.LocalCounts;
import org.ulpgc.tarantino.query.model.QueryPlacement.TermPlacement;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * {@code GET /internal/placement} (SPEC §6.8): what this worker holds, for the placement and memory reports and the
 * integrity check, called only between measurements. With {@code ?gc=true} it asks the JVM for a collection before it
 * reads the heap. The grid physical part is what the indexer's factory reads of this worker's member, and {@code null}
 * in design {@code local}. {@code documents} and {@code document_bytes} are those of this node's datalake, read by the
 * crawler's factory whatever the roles. {@code index_version}, {@code local}, {@code grid.published_*} and
 * {@code ?term=} come from the role {@code query}'s snapshot and grid placement reader.
 */
final class PlacementRoutes {

    static final String PATH = "/internal/placement";
    static final String GC = "gc";
    static final String TERM = "term";

    private final WorkerIdentity identity;
    private final String design;
    private final Supplier<Optional<GridStorage>> gridStorage;
    private final Supplier<StoredDocuments> storedDocuments;
    private final Supplier<QueryPlacement> queryPlacement;
    private final Function<String, Optional<TermPlacement>> termPlacement;
    private final Runtime runtime;

    PlacementRoutes(WorkerIdentity identity, String design, Supplier<Optional<GridStorage>> gridStorage,
                    Supplier<StoredDocuments> storedDocuments, Supplier<QueryPlacement> queryPlacement,
                    Function<String, Optional<TermPlacement>> termPlacement, Runtime runtime) {
        this.identity = identity;
        this.design = design;
        this.gridStorage = gridStorage;
        this.storedDocuments = storedDocuments;
        this.queryPlacement = queryPlacement;
        this.termPlacement = termPlacement;
        this.runtime = runtime;
    }

    void register(Javalin app) {
        app.get(PATH, this::answer);
    }

    private void answer(Context context) {
        context.json(placement(Boolean.parseBoolean(context.queryParam(GC)), context.queryParam(TERM)));
    }

    Placement placement(boolean collectFirst) {
        return placement(collectFirst, null);
    }

    Placement placement(boolean collectFirst, String term) {
        if (collectFirst) {
            runtime.gc();
        }
        double heapUsedMb = Mebibytes.of(runtime.totalMemory() - runtime.freeMemory());
        StoredDocuments stored = storedDocuments.get();
        QueryPlacement query = Optional.ofNullable(queryPlacement.get()).orElse(QueryPlacement.EMPTY);
        LocalPlacement local = LocalPlacement.of(query.local());
        GridPlacement grid = gridStorage.get().map(storage -> GridPlacement.of(storage, query.grid())).orElse(null);
        TermPlacement resolvedTerm = (term == null || term.isBlank()) ? null : termPlacement.apply(term).orElse(null);
        return new Placement(identity.workerId(), identity.node(), design, query.indexVersion(), heapUsedMb,
                stored.documents(), stored.bytes(), local, grid, resolvedTerm);
    }

    /** The answer, with its fields in the order of SPEC §6.8 and {@code term} included only when requested in {@code grid}. */
    record Placement(String workerId, String node, String design, String indexVersion, double heapUsedMb, Long documents,
                     Long documentBytes, LocalPlacement local, GridPlacement grid,
                     @JsonInclude(JsonInclude.Include.NON_NULL) TermPlacement term) {
    }

    /** {@code local} while the role {@code query} is active in design {@code local}. */
    record LocalPlacement(long batches, long entries, long postings, long books) {

        static LocalPlacement of(LocalCounts counts) {
            return counts == null ? null : new LocalPlacement(counts.batches(), counts.entries(), counts.postings(), counts.books());
        }
    }

    /** {@code grid}: this member's physical counts, and the published ones of the role {@code query}'s state. */
    record GridPlacement(List<String> members, boolean clusterSafe, int partitionsOwned, long entriesOwned,
                         long entriesBackup, long metadataOwned, long metadataBackup, double ownedCostMb,
                         double backupCostMb, Long publishedEntriesOwned, Long publishedPostingsOwned,
                         Long publishedMetadataOwned) {

        static GridPlacement of(GridStorage storage, GridPublishedCounts published) {
            return new GridPlacement(storage.members(), storage.clusterSafe(), storage.partitionsOwned(),
                    storage.entriesOwned(), storage.entriesBackup(), storage.metadataOwned(), storage.metadataBackup(),
                    storage.ownedCostMb(), storage.backupCostMb(),
                    published == null ? null : published.publishedEntriesOwned(),
                    published == null ? null : published.publishedPostingsOwned(),
                    published == null ? null : published.publishedMetadataOwned());
        }
    }
}
