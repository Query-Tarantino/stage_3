package org.ulpgc.tarantino.indexer;

import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.IMap;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.config.TarantinoService;
import org.ulpgc.tarantino.common.datalake.BookText;
import org.ulpgc.tarantino.common.datalake.DatalakePaths;
import org.ulpgc.tarantino.common.grid.GridBookMetadata;
import org.ulpgc.tarantino.common.grid.GridContracts;
import org.ulpgc.tarantino.common.grid.PostingKey;
import org.ulpgc.tarantino.common.grid.PostingSegment;
import org.ulpgc.tarantino.common.hazelcast.EmbeddedMember;
import org.ulpgc.tarantino.common.hazelcast.HazelcastMembers;
import org.ulpgc.tarantino.common.messaging.MessagingContracts;
import org.ulpgc.tarantino.common.model.BatchStatus;
import org.ulpgc.tarantino.common.model.BookStatus;
import org.ulpgc.tarantino.common.model.BookTask;
import org.ulpgc.tarantino.common.mongo.IndexState;
import org.ulpgc.tarantino.common.mongo.MongoCollections;
import org.ulpgc.tarantino.common.mongo.MongoDatabases;
import org.ulpgc.tarantino.common.mongo.MongoFields;
import org.ulpgc.tarantino.common.mongo.TemporaryMongoDatabase;
import org.ulpgc.tarantino.common.roles.RoleState;
import org.ulpgc.tarantino.common.startup.Connections;
import org.ulpgc.tarantino.indexer.commands.IndexerRole;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The indexer's part of rebuilding a grid index that lost its data (SPEC §5.3, step 7, and §5.4): with the maps of the
 * current generation emptied by hand, the role {@code indexer} fills the next generation from the documents of the
 * datalake, and once the generation is switched every term finds the same books it found before the loss. What
 * {@code control} does in a rebuild, opening it, reindexing the books and switching the pointer, is done here with its
 * writes.
 */
class GridRebuildTest {

    private static final String LOOPBACK = "127.0.0.1";
    private static final Duration WAIT = Duration.ofSeconds(60);
    private static final Duration POLL = Duration.ofMillis(100);
    private static final int FIRST_GENERATION = 1;
    private static final List<BookText> BOOKS = List.of(
            new BookText(11, "Title: Alice's Adventures in Wonderland\nAuthor: Lewis Carroll\nLanguage: English\n",
                    "Alice was beginning to get very tired of sitting by her sister on the bank, and of having nothing to do."),
            new BookText(84, "Title: Frankenstein\nAuthor: Mary Wollstonecraft Shelley\nLanguage: English\n",
                    "You will rejoice to hear that no disaster has accompanied the commencement of an enterprise."),
            new BookText(1342, "Title: Pride and Prejudice\nAuthor: Jane Austen\nLanguage: English\n",
                    "It is a truth universally acknowledged, that a single man in possession of a good fortune, must be in want of a wife."));

    @RegisterExtension
    final TemporaryMongoDatabase mongo = new TemporaryMongoDatabase();

    @TempDir
    Path datalake;

    private EmbeddedMember member;
    private IndexerRole role;

    @AfterEach
    void stopTheWorker() {
        if (role != null) {
            role.stop();
            within(() -> role.state() == RoleState.STOPPED);
        }
        if (member != null) {
            member.shutdown();
        }
    }

    @Test
    void fillsTheNextGenerationFromTheDocumentsOnceTheGridLostTheCurrentOne() throws IOException {
        TarantinoConfig config = config();
        MongoDatabase database = MongoDatabases.database(config.mongoUri());
        member = HazelcastMembers.start(config);
        Connections connections = new Connections(config.mongoUri(), database, member.broker(), member::instance);
        assertTrue(within(() -> connections.broker().connected()));
        database.getCollection(MongoCollections.INDEX_STATE).insertOne(new Document(MongoFields.ID, MongoCollections.CURRENT)
                .append(MongoFields.GENERATION, FIRST_GENERATION).append(MongoFields.DESIGN, "grid"));
        for (BookText book : BOOKS) {
            store(book);
            downloaded(database, book);
        }
        role = IndexerFactory.role(config, connections);
        role.start();
        enqueueEveryBook(connections);
        assertTrue(within(() -> publishedIn(database, FIRST_GENERATION) == BOOKS.size()));
        Map<String, Set<Integer>> booksByTermBefore = booksByTerm(database, FIRST_GENERATION);
        assertEquals(Set.of(11), booksByTermBefore.get("alice"));

        postings(FIRST_GENERATION).clear();
        metadata(FIRST_GENERATION).clear();
        int target = new IndexState(database).openRebuild();
        reindexInto(database, target);
        enqueueEveryBook(connections);
        assertTrue(within(() -> publishedIn(database, target) == BOOKS.size()));
        switchTo(database, target);

        assertEquals(target, new IndexState(database).currentGeneration());
        assertEquals(booksByTermBefore, booksByTerm(database, target));
        assertEquals(BOOKS.stream().map(BookText::bookId).collect(Collectors.toSet()), metadata(target).keySet());
        assertTrue(postings(FIRST_GENERATION).isEmpty());
    }

    private TarantinoConfig config() throws IOException {
        int hazelcastPort = freePort();
        return TarantinoConfig.from(Map.ofEntries(
                Map.entry("TARANTINO_MONGO_URI", mongo.uri()),
                Map.entry("TARANTINO_HAZELCAST", LOOPBACK + ":" + hazelcastPort),
                Map.entry("TARANTINO_HAZELCAST_PORT", String.valueOf(hazelcastPort)),
                Map.entry("TARANTINO_HAZELCAST_CLUSTER", "test-" + UUID.randomUUID()),
                Map.entry("TARANTINO_NODE", "n1"),
                Map.entry("TARANTINO_ADVERTISE_HOST", LOOPBACK),
                Map.entry("TARANTINO_INDEX_DESIGN", "grid"),
                Map.entry("TARANTINO_INDEX_BATCH", "2"),
                Map.entry("TARANTINO_BATCH_TIMEOUT_SECONDS", "1"),
                Map.entry("TARANTINO_DATALAKE", datalake.toString()),
                Map.entry("TARANTINO_WORKLOAD", Path.of("..", "..", "workload").toString())), TarantinoService.WORKER);
    }

    private void store(BookText book) throws IOException {
        DatalakePaths paths = new DatalakePaths(datalake);
        DatalakePaths.writeAtomically(paths.header(book.bookId()), book.header());
        DatalakePaths.writeAtomically(paths.body(book.bookId()), book.body());
    }

    private static void downloaded(MongoDatabase database, BookText book) {
        Date now = Date.from(Instant.now());
        states(database).insertOne(new Document(MongoFields.ID, book.bookId())
                .append(MongoFields.STATUS, BookStatus.DOWNLOADED.name())
                .append(MongoFields.LOCATIONS, List.of("n1"))
                .append(MongoFields.SHA256, book.sha256())
                .append(MongoFields.ENQUEUED_AT, now)
                .append(MongoFields.UPDATED_AT, now));
    }

    private static void enqueueEveryBook(Connections connections) {
        BOOKS.forEach(book -> connections.broker().queue(MessagingContracts.BOOKS_TO_INDEX)
                .offer(new BookTask(book.bookId(), Instant.now())));
    }

    private static void reindexInto(MongoDatabase database, int target) {
        Bson publishedBefore = Filters.and(Filters.eq(MongoFields.STATUS, BookStatus.PUBLISHED.name()),
                Filters.lt(MongoFields.GENERATION, target));
        states(database).updateMany(publishedBefore, List.of(
                new Document("$set", new Document(MongoFields.STATUS, BookStatus.DOWNLOADED.name())
                        .append(MongoFields.ENQUEUED_AT, "$$NOW").append(MongoFields.UPDATED_AT, "$$NOW")),
                new Document("$unset", MongoFields.BATCH_ID)));
    }

    private static void switchTo(MongoDatabase database, int target) {
        database.getCollection(MongoCollections.INDEX_STATE).updateOne(
                Filters.and(Filters.eq(MongoFields.ID, MongoCollections.CURRENT), Filters.eq(MongoFields.GENERATION, target - 1)),
                new Document("$set", new Document(MongoFields.GENERATION, target)));
    }

    private static long publishedIn(MongoDatabase database, int generation) {
        return states(database).countDocuments(Filters.and(Filters.eq(MongoFields.STATUS, BookStatus.PUBLISHED.name()),
                Filters.eq(MongoFields.GENERATION, generation)));
    }

    private Map<String, Set<Integer>> booksByTerm(MongoDatabase database, int generation) {
        Set<String> published = StreamSupport.stream(database.getCollection(MongoCollections.batches(generation))
                        .find(Filters.eq(MongoFields.STATUS, BatchStatus.PUBLISHED.name())).spliterator(), false)
                .map(batch -> batch.get(MongoFields.ID).toString())
                .collect(Collectors.toSet());
        return postings(generation).entrySet().stream()
                .filter(entry -> published.contains(entry.getKey().batchId()))
                .collect(Collectors.groupingBy(entry -> entry.getKey().term(), TreeMap::new,
                        Collectors.flatMapping(entry -> Arrays.stream(entry.getValue().bookIds()).boxed(),
                                Collectors.toCollection(TreeSet::new))));
    }

    private IMap<PostingKey, PostingSegment> postings(int generation) {
        return hazelcast().getMap(GridContracts.postings(generation));
    }

    private IMap<Integer, GridBookMetadata> metadata(int generation) {
        return hazelcast().getMap(GridContracts.metadata(generation));
    }

    private HazelcastInstance hazelcast() {
        return member.instance();
    }

    private static MongoCollection<Document> states(MongoDatabase database) {
        return database.getCollection(MongoCollections.BOOK_STATES);
    }

    private static boolean within(BooleanSupplier condition) {
        Instant deadline = Instant.now().plus(WAIT);
        while (!condition.getAsBoolean() && Instant.now().isBefore(deadline)) {
            try {
                Thread.sleep(POLL);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return condition.getAsBoolean();
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }
}
