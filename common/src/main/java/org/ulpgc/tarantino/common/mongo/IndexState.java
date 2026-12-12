package org.ulpgc.tarantino.common.mongo;

import com.mongodb.MongoServerException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.ReturnDocument;
import org.bson.Document;
import org.ulpgc.tarantino.common.config.IndexDesign;
import org.ulpgc.tarantino.common.model.RebuildStatus;

import java.util.List;
import java.util.Optional;

import static org.ulpgc.tarantino.common.mongo.MongoFields.DEGRADED_AT;
import static org.ulpgc.tarantino.common.mongo.MongoFields.DESIGN;
import static org.ulpgc.tarantino.common.mongo.MongoFields.GENERATION;
import static org.ulpgc.tarantino.common.mongo.MongoFields.ID;
import static org.ulpgc.tarantino.common.mongo.MongoFields.REQUESTED_AT;
import static org.ulpgc.tarantino.common.mongo.MongoFields.STATUS;
import static org.ulpgc.tarantino.common.mongo.MongoFields.SWITCHED_AT;
import static org.ulpgc.tarantino.common.mongo.MongoFields.TARGET_GENERATION;
import static org.ulpgc.tarantino.common.mongo.UpdatePipelines.NOW;
import static org.ulpgc.tarantino.common.mongo.UpdatePipelines.ifNull;
import static org.ulpgc.tarantino.common.mongo.UpdatePipelines.set;

/** The {@code index_state} collection, with the generation pointer and the rebuild (SPEC §4.3), and “Create the pointer” (SPEC §5.1). */
public class IndexState {

    /** The generation of a new {@code current} pointer, before any rebuild. */
    public static final int FIRST_GENERATION = 1;

    private static final int DUPLICATE_KEY = 11_000;
    private static final String ADD = "$add";

    private final MongoCollection<Document> collection;

    public IndexState(MongoDatabase database) {
        this.collection = database.getCollection(MongoCollections.INDEX_STATE);
    }

    /**
     * “Create the pointer” (SPEC §5.1): every process runs it at startup, and only the first one creates it, with its
     * design. Returns the design the pointer holds, which a process of another design must not run against (SPEC §11.1).
     */
    public String createPointer(IndexDesign design) {
        Document change = new Document(GENERATION, ifNull(GENERATION, FIRST_GENERATION))
                .append(SWITCHED_AT, ifNull(SWITCHED_AT, NOW))
                .append(DESIGN, ifNull(DESIGN, design.variableValue()));
        return collection.findOneAndUpdate(Filters.eq(ID, MongoCollections.CURRENT), set(change),
                new FindOneAndUpdateOptions().upsert(true).returnDocument(ReturnDocument.AFTER)).getString(DESIGN);
    }

    /**
     * The {@code current} pointer, read once: the generation that {@code query} serves and whether its {@code degraded_at}
     * is set (SPEC §4.3 and §11.3), so both come from the same write.
     */
    public CurrentPointer current() {
        return document(MongoCollections.CURRENT)
                .map(pointer -> new CurrentPointer(pointer.getInteger(GENERATION), pointer.get(DEGRADED_AT) != null))
                .orElseThrow(NoGenerationPointerException::new);
    }

    /** {@code current.generation}: the generation that {@code query} serves (SPEC §4.3). */
    public int currentGeneration() {
        return current().generation();
    }

    /** “Mark the index degraded” (SPEC §5.1): whether this call set {@code degraded_at} of {@code generation}. */
    public boolean markDegraded(int generation) {
        var filter = Filters.and(Filters.eq(ID, MongoCollections.CURRENT), Filters.eq(GENERATION, generation),
                Filters.eq(DEGRADED_AT, null));
        return collection.updateOne(filter, set(new Document(DEGRADED_AT, NOW))).getModifiedCount() == 1;
    }

    /** The generation to write: the target of a {@code RUNNING} rebuild, and the current one otherwise (SPEC §5.4). */
    public int writeGeneration() {
        return document(MongoCollections.REBUILD)
                .filter(rebuild -> RebuildStatus.RUNNING.name().equals(rebuild.getString(STATUS)))
                .map(rebuild -> rebuild.getInteger(TARGET_GENERATION))
                .orElseGet(this::currentGeneration);
    }

    /**
     * “Open a rebuild” (SPEC §5.1), for {@code POST /index/rebuild} and step 7 of the reconciliation (§5.3): returns the
     * {@code target_generation} of the rebuild left {@code RUNNING}, the one it opened or the one already running, whose
     * filter does not match, so the upsert fails with a duplicate key (§5.4).
     */
    public int openRebuild() {
        int generation = currentGeneration();
        try {
            return collection.findOneAndUpdate(Filters.and(Filters.eq(ID, MongoCollections.REBUILD), Filters.ne(STATUS, RebuildStatus.RUNNING.name())),
                    set(openingChange(generation)), new FindOneAndUpdateOptions().upsert(true).returnDocument(ReturnDocument.AFTER))
                    .getInteger(TARGET_GENERATION);
        } catch (MongoServerException e) {
            if (e.getCode() != DUPLICATE_KEY) {
                throw e;
            }
            return document(MongoCollections.REBUILD).orElseThrow().getInteger(TARGET_GENERATION);
        }
    }

    /**
     * Targets the generation after the last rebuild's target or, if there never was one, after {@code generation}. A
     * rebuild only finishes once the pointer is at its target, so both are the generation after the current one; reading
     * the old target in the same write means a switch between reading the pointer and writing cannot make the new
     * rebuild target the generation already being served (§5.4).
     */
    private static Document openingChange(int generation) {
        return new Document(TARGET_GENERATION, new Document(ADD, List.of(ifNull(TARGET_GENERATION, generation), 1)))
                .append(STATUS, RebuildStatus.RUNNING.name())
                .append(REQUESTED_AT, NOW)
                .append(SWITCHED_AT, null);
    }

    /** The generation of {@code current} and whether a member found that generation's index incomplete. */
    public record CurrentPointer(int generation, boolean degraded) {
    }

    private Optional<Document> document(String id) {
        return Optional.ofNullable(collection.find(Filters.eq(ID, id)).first());
    }
}
