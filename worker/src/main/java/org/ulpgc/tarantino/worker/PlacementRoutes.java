package org.ulpgc.tarantino.worker;

import io.javalin.Javalin;
import io.javalin.http.Context;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.crawler.model.book.StoredDocuments;
import org.ulpgc.tarantino.indexer.model.placement.GridStorage;
import org.ulpgc.tarantino.indexer.model.placement.Mebibytes;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * {@code GET /internal/placement} (SPEC §6.8): what this worker holds, for the placement and memory reports and the
 * integrity check, called only between measurements. With {@code ?gc=true} it asks the JVM for a collection before it
 * reads the heap. The grid part is what the indexer's factory reads of this worker's member, and {@code null} in design
 * {@code local}. {@code documents} and {@code document_bytes} are those of this node's datalake, read by the crawler's
 * factory whatever the roles. The parts the role {@code query} reports are {@code null} until it reports them.
 */
final class PlacementRoutes {

    static final String PATH = "/internal/placement";
    static final String GC = "gc";

    private final WorkerIdentity identity;
    private final String design;
    private final Supplier<Optional<GridStorage>> gridStorage;
    private final Supplier<StoredDocuments> storedDocuments;
    private final Runtime runtime;

    PlacementRoutes(WorkerIdentity identity, String design, Supplier<Optional<GridStorage>> gridStorage,
                    Supplier<StoredDocuments> storedDocuments, Runtime runtime) {
        this.identity = identity;
        this.design = design;
        this.gridStorage = gridStorage;
        this.storedDocuments = storedDocuments;
        this.runtime = runtime;
    }

    void register(Javalin app) {
        app.get(PATH, this::answer);
    }

    private void answer(Context context) {
        context.json(placement(Boolean.parseBoolean(context.queryParam(GC))));
    }

    Placement placement(boolean collectFirst) {
        if (collectFirst) {
            runtime.gc();
        }
        double heapUsedMb = Mebibytes.of(runtime.totalMemory() - runtime.freeMemory());
        StoredDocuments stored = storedDocuments.get();
        return new Placement(identity.workerId(), identity.node(), design, null, heapUsedMb, stored.documents(),
                stored.bytes(), null, gridStorage.get().map(GridPlacement::of).orElse(null));
    }

    /** The answer, with its fields in the order of SPEC §6.8. */
    record Placement(String workerId, String node, String design, String indexVersion, double heapUsedMb, Long documents,
                     Long documentBytes, LocalPlacement local, GridPlacement grid) {
    }

    /** {@code local} while the role {@code query} is active in design {@code local}. */
    record LocalPlacement(long batches, long entries, long postings, long books) {
    }

    /** {@code grid}: this member's physical counts, and the published ones of the role {@code query}'s state. */
    record GridPlacement(List<String> members, boolean clusterSafe, int partitionsOwned, long entriesOwned,
                         long entriesBackup, long metadataOwned, long metadataBackup, double ownedCostMb,
                         double backupCostMb, Long publishedEntriesOwned, Long publishedPostingsOwned,
                         Long publishedMetadataOwned) {

        static GridPlacement of(GridStorage storage) {
            return new GridPlacement(storage.members(), storage.clusterSafe(), storage.partitionsOwned(),
                    storage.entriesOwned(), storage.entriesBackup(), storage.metadataOwned(), storage.metadataBackup(),
                    storage.ownedCostMb(), storage.backupCostMb(), null, null, null);
        }
    }
}
