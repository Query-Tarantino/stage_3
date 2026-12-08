package org.ulpgc.tarantino.common.mongo;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.ulpgc.tarantino.common.config.IndexDesign;
import org.ulpgc.tarantino.common.model.RebuildStatus;

import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IndexStateTest {

    @RegisterExtension
    final TemporaryMongoDatabase mongo = new TemporaryMongoDatabase();

    @Test
    void twoServicesStartingAtOnceLeaveASinglePointerAtTheFirstGeneration() throws Exception {
        IndexState state = new IndexState(MongoDatabases.database(mongo.uri()));

        TwoAtOnce.call(() -> {
            state.createPointer(IndexDesign.LOCAL);
            return null;
        });

        assertEquals(1, pointers().countDocuments());
        Document pointer = pointers().find().first();
        assertEquals(1, pointer.getInteger(MongoFields.GENERATION));
        assertNotNull(pointer.getDate(MongoFields.SWITCHED_AT));
    }

    @Test
    void tellsTheSecondOfTwoProcessesOfDifferentDesignsWhichDesignTheDeploymentRuns() throws Exception {
        IndexState state = new IndexState(MongoDatabases.database(mongo.uri()));

        List<String> deployed = TwoAtOnce.call(() -> state.createPointer(IndexDesign.LOCAL), () -> state.createPointer(IndexDesign.GRID));

        assertEquals(1, pointers().countDocuments());
        assertEquals(deployed.get(0), deployed.get(1));
        assertEquals(pointers().find().first().getString(MongoFields.DESIGN), deployed.get(0));
    }

    @Test
    void keepsTheDesignOfAnExistingPointer() {
        IndexState state = new IndexState(MongoDatabases.database(mongo.uri()));
        state.createPointer(IndexDesign.GRID);

        assertEquals("grid", state.createPointer(IndexDesign.LOCAL));
    }

    @Test
    void keepsAnExistingPointer() {
        IndexState state = new IndexState(MongoDatabases.database(mongo.uri()));
        Date switchedAt = new Date(0);
        pointers().insertOne(new Document(MongoFields.ID, MongoCollections.CURRENT)
                .append(MongoFields.GENERATION, 3).append(MongoFields.SWITCHED_AT, switchedAt));

        state.createPointer(IndexDesign.LOCAL);

        Document pointer = pointers().find(Filters.eq(MongoFields.ID, MongoCollections.CURRENT)).first();
        assertEquals(3, pointer.getInteger(MongoFields.GENERATION));
        assertEquals(switchedAt, pointer.getDate(MongoFields.SWITCHED_AT));
    }

    @Test
    void readsTheCurrentGeneration() {
        IndexState state = new IndexState(MongoDatabases.database(mongo.uri()));
        state.createPointer(IndexDesign.LOCAL);

        assertEquals(1, state.currentGeneration());
    }

    @Test
    void hasNoGenerationUntilAServiceCreatesThePointer() {
        IndexState state = new IndexState(MongoDatabases.database(mongo.uri()));

        assertThrows(NoGenerationPointerException.class, state::currentGeneration);
        assertThrows(NoGenerationPointerException.class, state::current);
    }

    @Test
    void readsTheCurrentGenerationAndWhetherItIsDegradedAtOnce() {
        IndexState state = new IndexState(MongoDatabases.database(mongo.uri()));
        state.createPointer(IndexDesign.GRID);
        assertEquals(new IndexState.CurrentPointer(1, false), state.current());

        pointers().updateOne(Filters.eq(MongoFields.ID, MongoCollections.CURRENT), Updates.set(MongoFields.DEGRADED_AT, new Date()));

        assertEquals(new IndexState.CurrentPointer(1, true), state.current());
    }

    @Test
    void writesIntoTheTargetOnlyWhileARebuildRuns() {
        IndexState state = new IndexState(MongoDatabases.database(mongo.uri()));
        state.createPointer(IndexDesign.LOCAL);
        assertEquals(1, state.writeGeneration());

        pointers().insertOne(rebuild(RebuildStatus.RUNNING));
        assertEquals(2, state.writeGeneration());

        pointers().updateOne(Filters.eq(MongoFields.ID, MongoCollections.REBUILD), Updates.set(MongoFields.STATUS, RebuildStatus.DONE.name()));
        assertEquals(1, state.writeGeneration());
    }

    @Test
    void opensARebuildOfTheGenerationAfterTheCurrentOne() {
        IndexState state = new IndexState(MongoDatabases.database(mongo.uri()));
        state.createPointer(IndexDesign.GRID);

        assertEquals(2, state.openRebuild());

        Document opened = pointers().find(Filters.eq(MongoFields.ID, MongoCollections.REBUILD)).first();
        assertEquals(RebuildStatus.RUNNING.name(), opened.getString(MongoFields.STATUS));
        assertNotNull(opened.getDate(MongoFields.REQUESTED_AT));
        assertTrue(opened.containsKey(MongoFields.SWITCHED_AT) && opened.get(MongoFields.SWITCHED_AT) == null);
    }

    @Test
    void twoOpeningAtOnceLeaveOneRebuildAndBothGetItsTarget() throws Exception {
        IndexState state = new IndexState(MongoDatabases.database(mongo.uri()));
        state.createPointer(IndexDesign.GRID);

        List<Integer> targets = TwoAtOnce.call(state::openRebuild);

        assertEquals(List.of(2, 2), targets);
        assertEquals(1, pointers().countDocuments(Filters.eq(MongoFields.ID, MongoCollections.REBUILD)));
    }

    @Test
    void opensTheGenerationAfterTheLastTargetOnceThatRebuildIsDone() {
        IndexState state = new IndexState(MongoDatabases.database(mongo.uri()));
        state.createPointer(IndexDesign.GRID);
        pointers().insertOne(rebuild(RebuildStatus.DONE));

        assertEquals(3, state.openRebuild());
    }

    private static Document rebuild(RebuildStatus status) {
        return new Document(MongoFields.ID, MongoCollections.REBUILD).append(MongoFields.TARGET_GENERATION, 2)
                .append(MongoFields.STATUS, status.name());
    }

    private MongoCollection<Document> pointers() {
        return MongoDatabases.database(mongo.uri()).getCollection(MongoCollections.INDEX_STATE);
    }
}
