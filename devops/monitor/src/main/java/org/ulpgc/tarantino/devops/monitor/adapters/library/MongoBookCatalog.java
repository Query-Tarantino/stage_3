package org.ulpgc.tarantino.devops.monitor.adapters.library;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.Sorts;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.ulpgc.tarantino.common.mongo.MongoCollections;
import org.ulpgc.tarantino.common.mongo.MongoDatabases;
import org.ulpgc.tarantino.common.mongo.MongoFields;
import org.ulpgc.tarantino.devops.monitor.model.library.BookRecord;
import org.ulpgc.tarantino.devops.monitor.ports.BookCatalog;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/** {@code book_states} of the group's replica set, whose URI follows the group's server seats (SPEC §5). */
public final class MongoBookCatalog implements BookCatalog {

    private static final Bson FIELDS = Projections.include(MongoFields.STATUS, MongoFields.SHA256, MongoFields.LOCATIONS);

    private final Supplier<String> uri;

    public MongoBookCatalog(Supplier<String> uri) {
        this.uri = uri;
    }

    @Override
    public long count(Set<String> statuses) {
        return books().countDocuments(Filters.in(MongoFields.STATUS, statuses));
    }

    @Override
    public List<BookRecord> page(Set<String> statuses, int offset, int limit) {
        return books().find(Filters.in(MongoFields.STATUS, statuses)).projection(FIELDS).sort(Sorts.ascending(MongoFields.ID))
                .skip(offset).limit(limit).map(MongoBookCatalog::record).into(new ArrayList<>());
    }

    @Override
    public Optional<BookRecord> find(int bookId) {
        return Optional.ofNullable(books().find(Filters.eq(MongoFields.ID, bookId)).projection(FIELDS).first()).map(MongoBookCatalog::record);
    }

    private MongoCollection<Document> books() {
        return MongoDatabases.database(uri.get()).getCollection(MongoCollections.BOOK_STATES);
    }

    private static BookRecord record(Document book) {
        return new BookRecord(book.getInteger(MongoFields.ID), book.getString(MongoFields.STATUS), book.getString(MongoFields.SHA256),
                book.getList(MongoFields.LOCATIONS, String.class));
    }
}
