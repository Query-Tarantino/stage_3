package org.ulpgc.tarantino.worker;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.model.WorkerRegistration;
import org.ulpgc.tarantino.common.mongo.MongoCollections;
import org.ulpgc.tarantino.common.mongo.MongoDatabases;
import org.ulpgc.tarantino.common.mongo.MongoFields;
import org.ulpgc.tarantino.common.mongo.TemporaryMongoDatabase;
import org.ulpgc.tarantino.common.mongo.WorkerRegistry;
import org.ulpgc.tarantino.common.operations.RoleLog;
import org.ulpgc.tarantino.common.roles.Role;
import org.ulpgc.tarantino.common.roles.RoleNames;
import org.ulpgc.tarantino.common.roles.RoleState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.ulpgc.tarantino.common.mongo.UpdatePipelines.literal;
import static org.ulpgc.tarantino.common.mongo.UpdatePipelines.set;

class AssignmentLoopTest {

    private static final WorkerIdentity IDENTITY = new WorkerIdentity("n1-w1", "n1");
    private static final WorkerRegistration REGISTRATION = new WorkerRegistration(IDENTITY, "10.0.0.11", 7000, "local",
            Map.of(), "-", List.of(RoleNames.INDEXER));
    private static final String UNREACHABLE_MONGO = "mongodb://localhost:1/tarantino";

    @RegisterExtension
    final TemporaryMongoDatabase mongo = new TemporaryMongoDatabase();

    private final List<String> lines = new ArrayList<>();
    private final FakeRole crawler = new FakeRole(RoleNames.CRAWLER);
    private final FakeRole indexer = new FakeRole(RoleNames.INDEXER);

    @Test
    void theFirstBeatStartsTheRolesOfTheFirstAssignment() {
        AssignmentLoop loop = registeredLoop();

        loop.run();

        assertEquals(List.of("start"), indexer.calls);
        assertEquals(List.of(), crawler.calls);
        assertEquals(List.of("indexer STOPPED STARTING 1"), lines);
    }

    @Test
    void aNewAssignmentMovesTheRolesWithinTwoBeatsAndLeavesALinePerChange() {
        AssignmentLoop loop = registeredLoop();
        loop.run();
        indexer.finish();
        loop.run();

        assign(List.of(RoleNames.CRAWLER), 2);
        loop.run();
        crawler.finish();
        indexer.finish();
        loop.run();

        assertEquals(List.of("start", "stop"), indexer.calls);
        assertEquals(List.of("start"), crawler.calls);
        assertEquals(List.of("indexer STOPPED STARTING 1", "indexer STARTING ACTIVE 1", "crawler STOPPED STARTING 2",
                "indexer ACTIVE STOPPING 2", "crawler STARTING ACTIVE 2", "indexer STOPPING STOPPED 2"), lines);
        loop.run();
        assertEquals(List.of(RoleNames.CRAWLER), worker().getList(MongoFields.ROLES_ACTIVE, String.class));
    }

    @Test
    void aRoleThatFinishesItsChangeWithinTheCallStillLeavesALinePerChange() {
        AssignmentLoop loop = registeredLoop();
        indexer.finishesWithinTheCall = true;

        loop.run();
        assign(List.of(), 2);
        loop.run();

        assertEquals(List.of("indexer STOPPED STARTING 1", "indexer STARTING ACTIVE 1", "indexer ACTIVE STOPPING 2",
                "indexer STOPPING STOPPED 2"), lines);
    }

    @Test
    void aRoleThatFailsToStartLeavesItsTwoLinesAndTheOtherRolesStillFollowTheAssignment() {
        AssignmentLoop loop = registeredLoop();
        crawler.failsToStart = true;
        assign(List.of(RoleNames.CRAWLER, RoleNames.INDEXER), 2);

        loop.run();

        assertEquals(List.of("start"), indexer.calls);
        assertEquals(List.of("crawler STOPPED STARTING 2", "crawler STARTING STOPPED 2", "indexer STOPPED STARTING 2"), lines);
    }

    @Test
    void aRoleThatIsStillStartingIsNotStartedAgain() {
        AssignmentLoop loop = registeredLoop();

        loop.run();
        loop.run();

        assertEquals(List.of("start"), indexer.calls);
    }

    @Test
    void aRoleThatIsStoppingIsStartedAgainOnlyOnceItHasStopped() {
        AssignmentLoop loop = registeredLoop();
        loop.run();
        indexer.finish();
        assign(List.of(), 2);
        loop.run();

        assign(List.of(RoleNames.INDEXER), 3);
        loop.run();
        assertEquals(List.of("start", "stop"), indexer.calls);

        indexer.finish();
        loop.run();
        assertEquals(List.of("start", "stop", "start"), indexer.calls);
        assertEquals(List.of("indexer STOPPED STARTING 1", "indexer STARTING ACTIVE 1", "indexer ACTIVE STOPPING 2",
                "indexer STOPPING STOPPED 2", "indexer STOPPED STARTING 3"), lines);
    }

    @Test
    void aWorkerWhoseDocumentIsGoneRegistersAgainAndTakesItsFirstRolesOnTheNextBeat() {
        AssignmentLoop loop = registeredLoop();
        workers().deleteMany(Filters.empty());

        loop.run();
        assertEquals(List.of(RoleNames.INDEXER), worker().getList(MongoFields.ROLES_ASSIGNED, String.class));

        loop.run();
        assertEquals(List.of("start"), indexer.calls);
    }

    @Test
    void withMongoDownTheRolesKeepRunningAsTheyAre() {
        indexer.start();
        indexer.finish();
        indexer.calls.clear();
        AssignmentLoop loop = new AssignmentLoop(new WorkerRegistry(MongoDatabases.database(UNREACHABLE_MONGO)), REGISTRATION,
                roles(), new RecordingRoleLog());

        loop.run();

        assertEquals(List.of(), indexer.calls);
        assertEquals(RoleState.ACTIVE, indexer.state());
    }

    @Test
    void onceItStopsAssigningNoRoleIsStarted() {
        AssignmentLoop loop = registeredLoop();

        loop.stopAssigning();
        loop.run();

        assertEquals(List.of(), indexer.calls);
    }

    private AssignmentLoop registeredLoop() {
        WorkerRegistry registry = new WorkerRegistry(database());
        registry.register(REGISTRATION);
        return new AssignmentLoop(registry, REGISTRATION, roles(), new RecordingRoleLog());
    }

    private Map<String, Role> roles() {
        return Map.of(RoleNames.CRAWLER, crawler, RoleNames.INDEXER, indexer);
    }

    private void assign(List<String> roles, int number) {
        workers().updateOne(Filters.eq(MongoFields.ID, IDENTITY.workerId()),
                set(new Document(MongoFields.ROLES_ASSIGNED, literal(roles)).append(MongoFields.ASSIGNMENT, number)));
    }

    private Document worker() {
        return workers().find(Filters.eq(MongoFields.ID, IDENTITY.workerId())).first();
    }

    private MongoCollection<Document> workers() {
        return database().getCollection(MongoCollections.WORKERS);
    }

    private MongoDatabase database() {
        return MongoDatabases.database(mongo.uri());
    }

    /**
     * A role that records its calls and stays starting or stopping until the test finishes that change, unless it
     * finishes it within the call, or fails to start and is stopped again when the call returns.
     */
    private static final class FakeRole implements Role {

        private final String name;
        private final List<String> calls = new ArrayList<>();
        private RoleState state = RoleState.STOPPED;
        private boolean finishesWithinTheCall;
        private boolean failsToStart;

        private FakeRole(String name) {
            this.name = name;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public void start() {
            calls.add("start");
            state = RoleState.STARTING;
            if (failsToStart) {
                state = RoleState.STOPPED;
                throw new IllegalStateException("MongoDB does not answer");
            }
            finishWithinTheCall();
        }

        @Override
        public void stop() {
            calls.add("stop");
            state = RoleState.STOPPING;
            finishWithinTheCall();
        }

        @Override
        public RoleState state() {
            return state;
        }

        private void finishWithinTheCall() {
            if (finishesWithinTheCall) {
                finish();
            }
        }

        void finish() {
            state = switch (state) {
                case STARTING -> RoleState.ACTIVE;
                case STOPPING -> RoleState.STOPPED;
                default -> state;
            };
        }
    }

    private final class RecordingRoleLog extends RoleLog {

        RecordingRoleLog() {
            super(IDENTITY);
        }

        @Override
        public void write(String role, RoleState from, RoleState to, long assignment) {
            lines.add("%s %s %s %d".formatted(role, from, to, assignment));
        }
    }
}
