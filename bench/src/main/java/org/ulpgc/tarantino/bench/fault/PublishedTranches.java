package org.ulpgc.tarantino.bench.fault;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import org.bson.Document;
import org.ulpgc.tarantino.common.model.BookStatus;
import org.ulpgc.tarantino.common.mongo.MongoCollections;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.ulpgc.tarantino.common.mongo.MongoFields.ID;
import static org.ulpgc.tarantino.common.mongo.MongoFields.STATUS;

/**
 * Every book of the given tranches is {@code PUBLISHED}: tranche 1 at the baseline and both at the recovery (SPEC §8.4,
 * steps 1 and 6), as {@code book_states} says: MongoDB is the
 * source of truth for every state.
 */
final class PublishedTranches implements RecoveryCondition {

    static final List<String> TRANCHE1 = List.of("tranche1_ids.txt");
    static final List<String> BOTH_TRANCHES = List.of("tranche1_ids.txt", "tranche2_ids.txt");

    private final MongoCollection<Document> states;
    private final List<Integer> bookIds;

    PublishedTranches(MongoDatabase database, List<Integer> bookIds) {
        this.states = database.getCollection(MongoCollections.BOOK_STATES);
        this.bookIds = List.copyOf(bookIds);
    }

    static List<Integer> bookIdsOf(Path workload, List<String> tranches) {
        return tranches.stream().map(workload::resolve).flatMap(PublishedTranches::lines)
                .map(String::strip)
                .filter(line -> !line.isEmpty())
                .map(Integer::valueOf)
                .toList();
    }

    @Override
    public Optional<String> unmetAt(Instant now) {
        long published = states.countDocuments(Filters.and(Filters.in(ID, bookIds), Filters.eq(STATUS, BookStatus.PUBLISHED.name())));
        return published == bookIds.size()
                ? Optional.empty()
                : Optional.of(published + " of the " + bookIds.size() + " books of the tranches are " + BookStatus.PUBLISHED);
    }

    private static Stream<String> lines(Path file) {
        try {
            return Files.readAllLines(file).stream();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
