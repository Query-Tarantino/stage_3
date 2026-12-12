package org.ulpgc.tarantino.control.adapters.mongo;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.ReturnDocument;
import com.mongodb.client.model.UpdateOptions;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.ulpgc.tarantino.common.mongo.MongoCollections;
import org.ulpgc.tarantino.control.ports.LeaderLease;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

import static org.ulpgc.tarantino.common.mongo.MongoFields.HOLDER;
import static org.ulpgc.tarantino.common.mongo.MongoFields.ID;
import static org.ulpgc.tarantino.common.mongo.MongoFields.LAST_RECONCILIATION;
import static org.ulpgc.tarantino.common.mongo.MongoFields.LEASE_UNTIL;
import static org.ulpgc.tarantino.common.mongo.MongoFields.TERM;
import static org.ulpgc.tarantino.common.mongo.UpdatePipelines.NOW;
import static org.ulpgc.tarantino.common.mongo.UpdatePipelines.ifNull;
import static org.ulpgc.tarantino.common.mongo.UpdatePipelines.nowPlus;
import static org.ulpgc.tarantino.common.mongo.UpdatePipelines.set;

/**
 * The document {@code control-leader} of {@code cluster_state}: “Create the leader lease”, as an upsert that only
 * fills what is missing, and “Take or renew the leadership” (SPEC §5.1) without an upsert, because MongoDB does not
 * allow the {@code $expr} that compares {@code lease_until} with {@code $$NOW} in the filter of an upsert. A take or
 * renewal that matches nothing creates the lease again, which changes nothing while the document exists and brings it
 * back expired if it was deleted, so the next beat of some instance takes it.
 */
public class MongoLeaderLease implements LeaderLease {

    private static final int TERMS_BEFORE_THE_FIRST = 0;
    private static final int ONE_MORE_TERM = 1;

    private final MongoCollection<Document> clusterState;
    private final String holder;
    private final Duration lease;

    public MongoLeaderLease(MongoDatabase database, String holder, Duration lease) {
        this.clusterState = database.getCollection(MongoCollections.CLUSTER_STATE);
        this.holder = holder;
        this.lease = lease;
    }

    @Override
    public void create() {
        Document missingFieldsOnly = new Document(TERM, ifNull(TERM, TERMS_BEFORE_THE_FIRST)).append(LEASE_UNTIL, ifNull(LEASE_UNTIL, NOW));
        clusterState.updateOne(leaderDocument(), set(missingFieldsOnly), new UpdateOptions().upsert(true));
    }

    @Override
    public OptionalInt takeOrRenew() {
        Bson mineOrExpired = Filters.and(leaderDocument(), Filters.or(Filters.eq(HOLDER, holder), ServerTime.passed(LEASE_UNTIL)));
        FindOneAndUpdateOptions returnItAfter = new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER);
        return Optional.ofNullable(clusterState.findOneAndUpdate(mineOrExpired, takeOrRenewPipeline(), returnItAfter))
                .map(leader -> OptionalInt.of(leader.getInteger(TERM)))
                .orElseGet(this::followAfterCreatingAMissingLease);
    }

    private OptionalInt followAfterCreatingAMissingLease() {
        create();
        return OptionalInt.empty();
    }

    @Override
    public boolean held() {
        return clusterState.find(mineAndAlive()).projection(Projections.include(ID)).first() != null;
    }

    @Override
    public boolean recordReconciliation() {
        return clusterState.updateOne(mineAndAlive(), set(new Document(LAST_RECONCILIATION, NOW))).getMatchedCount() == 1;
    }

    @Override
    public Optional<Instant> lastReconciliation() {
        return Optional.ofNullable(clusterState.find(leaderDocument()).projection(Projections.include(LAST_RECONCILIATION)).first())
                .map(leader -> leader.getDate(LAST_RECONCILIATION))
                .map(Date::toInstant);
    }

    private Bson mineAndAlive() {
        return Filters.and(leaderDocument(), Filters.eq(HOLDER, holder), ServerTime.notPassed(LEASE_UNTIL));
    }

    private List<Document> takeOrRenewPipeline() {
        Document sameTermIfMine = new Document("$cond", List.of(new Document("$eq", List.of("$" + HOLDER, holder)), "$" + TERM,
                new Document("$add", List.of(ifNull(TERM, TERMS_BEFORE_THE_FIRST), ONE_MORE_TERM))));
        return set(new Document(TERM, sameTermIfMine).append(HOLDER, holder).append(LEASE_UNTIL, nowPlus(lease)));
    }

    private static Bson leaderDocument() {
        return Filters.eq(ID, MongoCollections.CONTROL_LEADER);
    }
}
