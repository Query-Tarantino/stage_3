package org.ulpgc.tarantino.control.adapters.mongo;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.UpdateOptions;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.ulpgc.tarantino.common.mongo.MongoCollections;
import org.ulpgc.tarantino.common.mongo.MongoDatabases;
import org.ulpgc.tarantino.common.mongo.MongoFields;
import org.ulpgc.tarantino.common.mongo.TemporaryMongoDatabase;
import org.ulpgc.tarantino.common.mongo.TwoAtOnce;

import java.time.Duration;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.ulpgc.tarantino.common.mongo.UpdatePipelines.nowPlus;
import static org.ulpgc.tarantino.common.mongo.UpdatePipelines.set;

class MongoLeaderLeaseTest {

    private static final String N1 = "control-n1";
    private static final String N2 = "control-n2";
    private static final String N3 = "control-n3";
    private static final Duration LEASE = Duration.ofSeconds(6);
    private static final Duration EXPIRED = Duration.ofSeconds(-1);
    private static final Duration AT_THE_BOUNDARY = Duration.ofMillis(20);

    @RegisterExtension
    final TemporaryMongoDatabase mongo = new TemporaryMongoDatabase();

    @Test
    void nobodyLeadsBeforeTheLeaseIsCreated() {
        assertEquals(OptionalInt.empty(), lease(N1).takeOrRenew());
    }

    @Test
    void aDeletedLeaseIsCreatedAgainByTheBeatThatFindsItMissingAndTakenOnTheNext() {
        lease(N1).create();
        lease(N1).takeOrRenew();
        clusterState().deleteOne(Filters.eq(MongoFields.ID, MongoCollections.CONTROL_LEADER));

        assertEquals(OptionalInt.empty(), lease(N1).takeOrRenew());
        assertFalse(leader().containsKey(MongoFields.HOLDER));
        assertFalse(lease(N1).held());

        assertEquals(OptionalInt.of(1), lease(N2).takeOrRenew());
        assertEquals(N2, leader().getString(MongoFields.HOLDER));
    }

    @Test
    void aFollowerThatFindsTheLeaseHeldLeavesItAsItIs() {
        lease(N1).create();
        lease(N1).takeOrRenew();
        Document before = leader();

        assertEquals(OptionalInt.empty(), lease(N2).takeOrRenew());

        assertEquals(before, leader());
    }

    @Test
    void twoInstancesCreatingTheLeaseAtOnceLeaveOneExpiredLeaseWithoutAHolder() throws Exception {
        TwoAtOnce.call(() -> created(N1), () -> created(N2));

        assertEquals(1, clusterState().countDocuments());
        assertFalse(leader().containsKey(MongoFields.HOLDER));
        assertEquals(0, leader().getInteger(MongoFields.TERM));
        assertFalse(lease(N1).held());
    }

    @Test
    void creatingTheLeaseAgainLeavesAHeldOneAsItIs() {
        lease(N1).create();
        lease(N1).takeOrRenew();

        lease(N2).create();

        assertEquals(N1, leader().getString(MongoFields.HOLDER));
        assertEquals(1, leader().getInteger(MongoFields.TERM));
        assertTrue(lease(N1).held());
    }

    @Test
    void theFirstInstanceTakesTheFirstTerm() {
        lease(N1).create();

        assertEquals(OptionalInt.of(1), lease(N1).takeOrRenew());

        assertEquals(N1, leader().getString(MongoFields.HOLDER));
    }

    @Test
    void onlyOneOfTwoInstancesAtOnceTakesALeadershipNobodyHeld() throws Exception {
        lease(N1).create();

        List<OptionalInt> outcomes = TwoAtOnce.call(() -> lease(N1).takeOrRenew(), () -> lease(N2).takeOrRenew());

        assertEquals(List.of(OptionalInt.of(1)), outcomes.stream().filter(OptionalInt::isPresent).toList());
        assertEquals(outcomes.getFirst().isPresent() ? N1 : N2, leader().getString(MongoFields.HOLDER));
    }

    @Test
    void onlyOneOfTwoInstancesAtOnceTakesALeaseThatJustExpired() throws Exception {
        held(N3, 4, EXPIRED);

        List<OptionalInt> outcomes = TwoAtOnce.call(() -> lease(N1).takeOrRenew(), () -> lease(N2).takeOrRenew());

        assertEquals(List.of(OptionalInt.of(5)), outcomes.stream().filter(OptionalInt::isPresent).toList());
        assertEquals(outcomes.getFirst().isPresent() ? N1 : N2, leader().getString(MongoFields.HOLDER));
    }

    @Test
    void atTheLeaseBoundaryEitherTheHolderRenewsOrAnotherTakesButNeverBoth() throws Exception {
        held(N1, 3, AT_THE_BOUNDARY);

        List<OptionalInt> outcomes = TwoAtOnce.call(() -> lease(N1).takeOrRenew(), () -> lease(N2).takeOrRenew());

        List<OptionalInt> won = outcomes.stream().filter(OptionalInt::isPresent).toList();
        assertEquals(1, won.size());
        boolean holderRenewed = outcomes.getFirst().isPresent();
        assertEquals(holderRenewed ? N1 : N2, leader().getString(MongoFields.HOLDER));
        assertEquals(OptionalInt.of(holderRenewed ? 3 : 4), won.getFirst());
        assertEquals(won.getFirst().getAsInt(), leader().getInteger(MongoFields.TERM));
    }

    @Test
    void theHolderRenewsItsLeaseInTheSameTerm() {
        held(N1, 3, Duration.ofSeconds(1));
        Date before = leader().getDate(MongoFields.LEASE_UNTIL);

        assertEquals(OptionalInt.of(3), lease(N1).takeOrRenew());

        assertTrue(leader().getDate(MongoFields.LEASE_UNTIL).after(before));
    }

    @Test
    void noInstanceTakesTheLiveLeaseOfAnother() {
        lease(N1).create();
        lease(N1).takeOrRenew();

        assertEquals(OptionalInt.empty(), lease(N2).takeOrRenew());

        assertEquals(N1, leader().getString(MongoFields.HOLDER));
        assertEquals(1, leader().getInteger(MongoFields.TERM));
    }

    @Test
    void onlyItsHolderHoldsTheLeaseAndOnlyUntilItExpires() {
        lease(N1).create();
        lease(N1).takeOrRenew();

        assertTrue(lease(N1).held());
        assertFalse(lease(N2).held());

        held(N1, 1, EXPIRED);
        assertFalse(lease(N1).held());
    }

    @Test
    void aPassRecordedByTheLeaderIsReadByEveryOtherInstance() {
        lease(N1).create();
        lease(N1).takeOrRenew();

        assertTrue(lease(N1).recordReconciliation());

        assertEquals(leader().getDate(MongoFields.LAST_RECONCILIATION).toInstant(), lease(N2).lastReconciliation().orElseThrow());
    }

    @Test
    void nothingIsRecordedBeforeTheFirstWholePass() {
        lease(N1).create();

        assertEquals(Optional.empty(), lease(N2).lastReconciliation());
    }

    @Test
    void aFormerLeaderWhoseLeaseExpiredRecordsNothing() {
        held(N1, 1, EXPIRED);

        assertFalse(lease(N1).recordReconciliation());

        assertFalse(leader().containsKey(MongoFields.LAST_RECONCILIATION));
    }

    @Test
    void ofTwoInstancesRecordingAtOnceOnlyTheHolderRecords() throws Exception {
        lease(N1).create();
        lease(N1).takeOrRenew();

        List<Boolean> outcomes = TwoAtOnce.call(() -> lease(N1).recordReconciliation(), () -> lease(N2).recordReconciliation());

        assertEquals(List.of(true, false), outcomes);
    }

    private void held(String holder, int term, Duration leaseLeft) {
        clusterState().updateOne(Filters.eq(MongoFields.ID, MongoCollections.CONTROL_LEADER),
                set(new Document(MongoFields.HOLDER, holder).append(MongoFields.TERM, term).append(MongoFields.LEASE_UNTIL, nowPlus(leaseLeft))),
                new UpdateOptions().upsert(true));
    }

    private boolean created(String holder) {
        lease(holder).create();
        return true;
    }

    private MongoLeaderLease lease(String holder) {
        return new MongoLeaderLease(database(), holder, LEASE);
    }

    private Document leader() {
        return clusterState().find(Filters.eq(MongoFields.ID, MongoCollections.CONTROL_LEADER)).first();
    }

    private MongoCollection<Document> clusterState() {
        return database().getCollection(MongoCollections.CLUSTER_STATE);
    }

    private MongoDatabase database() {
        return MongoDatabases.database(mongo.uri());
    }
}
