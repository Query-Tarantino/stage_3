package org.ulpgc.tarantino.bench.held;

import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

/**
 * {@code held.json} (SPEC §8.4, step 3): what the workers of the nodes about to stop hold right before the fault, their
 * {@code DOWNLOADING} books and their {@code WRITING} batches, and those workers as {@code GET /control/workers}
 * listed them. {@code bench integrity} and the takeover times read it to tell how each piece of that work ended.
 */
public record HeldWork(Instant heldAt, List<String> nodes, List<HeldWorker> workers, List<HeldBook> books, List<HeldBatch> batches) {

    static final String FILE_NAME = "held.json";

    public Path writeTo(Path runDirectory) {
        try {
            return Files.writeString(runDirectory.resolve(FILE_NAME), TarantinoJson.write(this));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A worker of a node about to stop, with the roles it was assigned and the ones it ran. */
    public record HeldWorker(String workerId, String node, boolean alive, List<String> rolesAssigned, List<String> rolesActive,
                             int assignment) {
    }

    /** A {@code DOWNLOADING} book and the claim its owner held. */
    public record HeldBook(int bookId, String owner, String claimId, Instant leaseUntil) {
    }

    /** A {@code WRITING} batch, its claim and the books in {@code INDEXING} that carry its {@code batch_id}. */
    public record HeldBatch(String batchId, int generation, String owner, String claimId, Instant leaseUntil, List<Integer> bookIds) {
    }
}
