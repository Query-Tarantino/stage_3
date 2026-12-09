package org.ulpgc.tarantino.control.adapters.mongo;

import com.mongodb.client.model.Filters;
import org.bson.Document;
import org.bson.conversions.Bson;

import java.time.Duration;
import java.util.List;

import static org.ulpgc.tarantino.common.mongo.UpdatePipelines.NOW;

/**
 * Filters and expressions that compare a date with the Mongo server's time, {@code $$NOW}, as every expiration of SPEC
 * §5.1 does.
 */
final class ServerTime {

    private ServerTime() {
    }

    /** {@code {$expr: {$lte: ["$field", "$$NOW"]}}}: the date in the field has already passed. */
    static Bson passed(String field) {
        return Filters.expr(new Document("$lte", List.of("$" + field, NOW)));
    }

    /** {@code {$expr: {$gt: ["$field", "$$NOW"]}}}: the date in the field has not passed yet. */
    static Bson notPassed(String field) {
        return Filters.expr(new Document("$gt", List.of("$" + field, NOW)));
    }

    /** {@code {$expr: {$lte: ["$field", {$subtract: ["$$NOW", millis]}]}}}: the date in the field is at least that old. */
    static Bson olderThan(String field, Duration age) {
        Document nowMinusAge = new Document("$subtract", List.of(NOW, age.toMillis()));
        return Filters.expr(new Document("$lte", List.of("$" + field, nowMinusAge)));
    }

    /** {@code {$gt: ["$field", {$subtract: ["$$NOW", millis]}]}}: whether the date in the field is younger than that age. */
    static Document newerThan(String field, Duration age) {
        Document nowMinusAge = new Document("$subtract", List.of(NOW, age.toMillis()));
        return new Document("$gt", List.of("$" + field, nowMinusAge));
    }
}
