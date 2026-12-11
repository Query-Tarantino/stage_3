package org.ulpgc.tarantino.control.adapters.mongo;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.Sorts;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.ulpgc.tarantino.common.model.BookStatus;
import org.ulpgc.tarantino.common.mongo.MongoCollections;
import org.ulpgc.tarantino.control.model.UnderReplicatedBook;
import org.ulpgc.tarantino.control.ports.DocumentCopies;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.ulpgc.tarantino.common.mongo.MongoFields.ID;
import static org.ulpgc.tarantino.common.mongo.MongoFields.LOCATIONS;
import static org.ulpgc.tarantino.common.mongo.MongoFields.SHA256;
import static org.ulpgc.tarantino.common.mongo.MongoFields.STATUS;
import static org.ulpgc.tarantino.common.mongo.MongoFields.UPDATED_AT;
import static org.ulpgc.tarantino.common.mongo.UpdatePipelines.NOW;
import static org.ulpgc.tarantino.common.mongo.UpdatePipelines.literal;
import static org.ulpgc.tarantino.common.mongo.UpdatePipelines.set;

/** The books of step 8 of SPEC §5.3 and “Add a location” (SPEC §5.1), over {@code book_states}. */
public class MongoDocumentCopies implements DocumentCopies {

    private static final List<String> WITH_DOCUMENTS =
            Stream.of(BookStatus.DOWNLOADED, BookStatus.INDEXING, BookStatus.PUBLISHED).map(BookStatus::name).toList();
    private static final String FIELD = "$";
    private static final int AT_LEAST_ONE = 1;

    private final MongoCollection<Document> states;

    public MongoDocumentCopies(MongoDatabase database) {
        this.states = database.getCollection(MongoCollections.BOOK_STATES);
    }

    @Override
    public List<UnderReplicatedBook> underReplicated(List<String> nodes, int needed, int limit) {
        return underReplicatedAfter(nodes, needed, limit, 0);
    }

    @Override
    public List<UnderReplicatedBook> underReplicatedAfter(List<String> nodes, int needed, int limit, int after) {
        Document heldOnNodes = heldOn(nodes);
        Bson someButFewCopies = Filters.expr(new Document("$and", List.of(
                new Document("$gte", List.of(heldOnNodes, AT_LEAST_ONE)),
                new Document("$lt", List.of(heldOnNodes, needed)))));
        return states.find(Filters.and(Filters.in(STATUS, WITH_DOCUMENTS), someButFewCopies, Filters.gt(ID, after)))
                .projection(Projections.include(ID, SHA256, LOCATIONS))
                .sort(Sorts.ascending(ID))
                .limit(limit)
                .map(state -> new UnderReplicatedBook(state.getInteger(ID), state.getString(SHA256), state.getList(LOCATIONS, String.class)))
                .into(new ArrayList<>());
    }

    @Override
    public long countUnderReplicated(List<String> nodes, int needed) {
        Bson fewCopies = Filters.expr(new Document("$lt", List.of(heldOn(nodes), needed)));
        return states.countDocuments(Filters.and(Filters.in(STATUS, WITH_DOCUMENTS), fewCopies));
    }

    @Override
    public boolean addLocation(int bookId, String sha256, String node) {
        Bson sameDocument = Filters.and(Filters.eq(ID, bookId), Filters.in(STATUS, WITH_DOCUMENTS), Filters.eq(SHA256, sha256));
        Document locationsWithNode = new Document("$cond", List.of(
                new Document("$in", List.of(literal(node), FIELD + LOCATIONS)),
                FIELD + LOCATIONS,
                new Document("$concatArrays", List.of(FIELD + LOCATIONS, List.of(literal(node))))));
        return states.updateOne(sameDocument, set(new Document(LOCATIONS, locationsWithNode).append(UPDATED_AT, NOW)))
                .getMatchedCount() == 1;
    }

    private static Document heldOn(List<String> nodes) {
        return new Document("$size", new Document("$setIntersection",
                List.of(new Document("$ifNull", List.of(FIELD + LOCATIONS, List.of())), literal(nodes))));
    }
}
