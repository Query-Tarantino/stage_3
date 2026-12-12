package org.ulpgc.tarantino.query.adapters.mongo;

import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Projections;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.ulpgc.tarantino.common.mongo.MongoCollections;
import org.ulpgc.tarantino.query.model.BatchSegment;
import org.ulpgc.tarantino.query.model.BatchSegment.CompactPostings;
import org.ulpgc.tarantino.query.model.BookDetails;
import org.ulpgc.tarantino.query.model.Snapshot.BookFilter;
import org.ulpgc.tarantino.query.ports.BatchLoader;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.ulpgc.tarantino.common.mongo.MongoFields.AUTHOR;
import static org.ulpgc.tarantino.common.mongo.MongoFields.AUTHOR_TERMS;
import static org.ulpgc.tarantino.common.mongo.MongoFields.BATCH_ID;
import static org.ulpgc.tarantino.common.mongo.MongoFields.BOOK_IDS;
import static org.ulpgc.tarantino.common.mongo.MongoFields.ID;
import static org.ulpgc.tarantino.common.mongo.MongoFields.LANGUAGES;
import static org.ulpgc.tarantino.common.mongo.MongoFields.ORIGINAL_YEAR;
import static org.ulpgc.tarantino.common.mongo.MongoFields.TERM;
import static org.ulpgc.tarantino.common.mongo.MongoFields.TFS;
import static org.ulpgc.tarantino.common.mongo.MongoFields.TITLE;
import static org.ulpgc.tarantino.common.mongo.MongoFields.YEAR;

/**
 * Loads one published batch from {@code postings_g<n>} and {@code metadata_g<n>} into an immutable {@link BatchSegment}
 * for design {@code local} (SPEC §11.2).
 */
public class MongoBatchLoader implements BatchLoader {

    private final MongoDatabase database;

    public MongoBatchLoader(MongoDatabase database) {
        this.database = database;
    }

    @Override
    public BatchSegment load(int generation, String batchId, Collection<Integer> bookIds) {
        Map<String, CompactPostings> postings = loadPostings(generation, batchId);
        Map<Integer, BookDetails> books = new HashMap<>();
        Map<Integer, BookFilter> filters = new HashMap<>();
        if (!bookIds.isEmpty()) {
            loadMetadata(generation, bookIds, books, filters);
        }
        return new BatchSegment(postings, books, filters);
    }

    private Map<String, CompactPostings> loadPostings(int generation, String batchId) {
        Map<String, CompactPostings> postings = new HashMap<>();
        database.getCollection(MongoCollections.postings(generation))
                .find(Filters.eq(BATCH_ID, new ObjectId(batchId)))
                .projection(Projections.include(TERM, BOOK_IDS, TFS))
                .forEach(doc -> postings.put(
                        doc.getString(TERM),
                        new CompactPostings(
                                toIntArray(doc.getList(BOOK_IDS, Integer.class, List.of())),
                                toIntArray(doc.getList(TFS, Integer.class, List.of())))));
        return postings;
    }

    private void loadMetadata(
            int generation,
            Collection<Integer> bookIds,
            Map<Integer, BookDetails> books,
            Map<Integer, BookFilter> filters) {
        database.getCollection(MongoCollections.metadata(generation))
                .find(Filters.in(ID, bookIds))
                .projection(Projections.include(ID, TITLE, AUTHOR, AUTHOR_TERMS, LANGUAGES, YEAR, ORIGINAL_YEAR))
                .forEach(doc -> readBook(doc, books, filters));
    }

    private static void readBook(Document doc, Map<Integer, BookDetails> books, Map<Integer, BookFilter> filters) {
        int bookId = doc.getInteger(ID);
        List<String> authorTerms = doc.getList(AUTHOR_TERMS, String.class, List.of());
        List<String> languages = doc.getList(LANGUAGES, String.class, List.of());
        String language = languages.isEmpty() ? null : languages.getFirst();
        Integer year = doc.getInteger(YEAR);
        books.put(bookId, new BookDetails(bookId, doc.getString(TITLE), doc.getString(AUTHOR),
                language, languages, year, doc.getInteger(ORIGINAL_YEAR)));
        filters.put(bookId, new BookFilter(authorTerms, languages, year));
    }

    private static int[] toIntArray(List<Integer> values) {
        int[] array = new int[values.size()];
        for (int i = 0; i < values.size(); i++) {
            array[i] = values.get(i);
        }
        return array;
    }
}
