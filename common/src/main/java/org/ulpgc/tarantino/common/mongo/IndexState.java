package org.ulpgc.tarantino.common.mongo;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.ReturnDocument;
import org.bson.Document;
import org.ulpgc.tarantino.common.config.IndexDesign;
import org.ulpgc.tarantino.common.model.RebuildStatus;

import java.util.Optional;

import static org.ulpgc.tarantino.common.mongo.MongoFields.DESIGN;
import static org.ulpgc.tarantino.common.mongo.MongoFields.GENERATION;
import static org.ulpgc.tarantino.common.mongo.MongoFields.ID;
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

    /** {@code current.generation}: the generation that {@code query} serves (SPEC §4.3). */
    public int currentGeneration() {
        return document(MongoCollections.CURRENT)
                .map(pointer -> pointer.getInteger(GENERATION))
                .orElseThrow(NoGenerationPointerException::new);
    }

    /** The generation to write: the target of a {@code RUNNING} rebuild, and the current one otherwise (SPEC §5.4). */
    public int writeGeneration() {
        return document(MongoCollections.REBUILD)
                .filter(rebuild -> RebuildStatus.RUNNING.name().equals(rebuild.getString(STATUS)))
                .map(rebuild -> rebuild.getInteger(TARGET_GENERATION))
                .orElseGet(this::currentGeneration);
    }

    private Optional<Document> document(String id) {
        return Optional.ofNullable(collection.find(Filters.eq(ID, id)).first());
    }
}
