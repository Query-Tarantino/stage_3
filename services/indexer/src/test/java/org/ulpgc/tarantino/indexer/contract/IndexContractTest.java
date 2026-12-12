package org.ulpgc.tarantino.indexer.contract;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.ulpgc.tarantino.common.hazelcast.TwoMembers;
import org.ulpgc.tarantino.common.http.ProblemException;
import org.ulpgc.tarantino.common.model.ProblemCode;
import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.mongo.MongoDatabases;
import org.ulpgc.tarantino.common.mongo.TemporaryMongoDatabase;
import org.ulpgc.tarantino.indexer.adapters.grid.GridIndexWriter;
import org.ulpgc.tarantino.indexer.adapters.mongo.MongoIndexWriter;
import org.ulpgc.tarantino.indexer.model.batch.Batch;
import org.ulpgc.tarantino.indexer.model.book.BookMetadata;
import org.ulpgc.tarantino.indexer.model.terms.BatchPostings;
import org.ulpgc.tarantino.indexer.ports.IndexWriter;
import org.ulpgc.tarantino.query.adapters.grid.GridMetadataReader;
import org.ulpgc.tarantino.query.adapters.grid.GridPostingsReader;
import org.ulpgc.tarantino.query.adapters.local.LocalMetadataReader;
import org.ulpgc.tarantino.query.adapters.local.LocalPostingsReader;
import org.ulpgc.tarantino.query.adapters.mongo.MongoBatchLoader;
import org.ulpgc.tarantino.query.model.BatchSegment;
import org.ulpgc.tarantino.query.model.BookDetails;
import org.ulpgc.tarantino.query.model.LocalIndexCopy;
import org.ulpgc.tarantino.query.model.SearchResult;
import org.ulpgc.tarantino.query.model.Snapshot.BookFilter;
import org.ulpgc.tarantino.query.model.TermPostings;
import org.ulpgc.tarantino.query.ports.MetadataReader;
import org.ulpgc.tarantino.query.ports.PostingsReader;

import java.io.IOException;
import java.time.Duration;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The index contract of {@code SPEC.md} §9: for the same batches, what each design's {@link IndexWriter} writes, that
 * design's {@link PostingsReader} and {@link MetadataReader} read back identically. Design {@code local} writes to
 * MongoDB and reads from the copy {@code query} loads from it; design {@code grid} writes through one Hazelcast member
 * and reads through the other. Both designs are held to the same expected answers, so a difference between them fails
 * here before it reaches the lab.
 */
class IndexContractTest {

    private static final int GENERATION = 1;
    private static final Duration PEER_TIMEOUT = Duration.ofSeconds(5);
    private static final WorkerIdentity READER = new WorkerIdentity("n2-w1", "n2");

    private static final Batch FIRST = new Batch(new ObjectId().toHexString(), "first-claim", GENERATION);
    private static final Batch SECOND = new Batch(new ObjectId().toHexString(), "second-claim", GENERATION);
    private static final int NEXT_GENERATION = GENERATION + 1;
    private static final Batch REBUILT = new Batch(new ObjectId().toHexString(), "rebuild-claim", NEXT_GENERATION);
    private static final List<BookMetadata> FIRST_BOOKS = List.of(
            new BookMetadata(1342, "Pride and Prejudice", "Jane Austen", List.of("jane", "austen"), List.of("en"),
                    List.of("English"), 1998, 1813),
            new BookMetadata(84, "Frankenstein", "Mary Wollstonecraft Shelley", List.of("mary", "wollstonecraft", "shelley"),
                    List.of("en", "fr"), List.of("English", "French"), 1993, null));
    private static final List<BookMetadata> SECOND_BOOKS = List.of(
            new BookMetadata(2600, "War and Peace", null, List.of(), List.of(), List.of(), null, null));
    private static final Map<Integer, Map<String, Integer>> FIRST_FREQUENCIES = Map.of(
            1342, Map.of("pride", 55, "prejudice", 12, "elizabeth", 634),
            84, Map.of("pride", 6, "monster", 31));
    private static final Map<Integer, Map<String, Integer>> SECOND_FREQUENCIES = Map.of(
            2600, Map.of("pride", 30, "war", 290));
    private static final int UNWRITTEN_BOOK = 11;
    private static final List<String> TERMS = List.of("pride", "prejudice", "elizabeth", "monster", "war", "unwritten");

    @RegisterExtension
    final TemporaryMongoDatabase mongo = new TemporaryMongoDatabase();

    static Stream<Named<DesignUnderTest>> designs() {
        return Stream.of(Named.of("local", LocalDesign::new), Named.of("grid", mongo -> new GridDesign()));
    }

    @ParameterizedTest
    @MethodSource("designs")
    void readsBackEveryTermOfABatchAsItWasWritten(DesignUnderTest designUnderTest) throws IOException {
        try (Design design = designUnderTest.open(mongo)) {
            design.publish(FIRST, FIRST_BOOKS, FIRST_FREQUENCIES);

            assertEquals(written(FIRST_FREQUENCIES), byTerm(design.postings(GENERATION).postings(GENERATION, TERMS, List.of(FIRST.batchId()))));
        }
    }

    @ParameterizedTest
    @MethodSource("designs")
    void readsOnlyTheBatchesItIsAskedFor(DesignUnderTest designUnderTest) throws IOException {
        try (Design design = designUnderTest.open(mongo)) {
            design.publish(FIRST, FIRST_BOOKS, FIRST_FREQUENCIES);
            design.publish(SECOND, SECOND_BOOKS, SECOND_FREQUENCIES);

            assertEquals(booksByTerm(FIRST_FREQUENCIES),
                    booksByTerm(design.postings(GENERATION).postings(GENERATION, TERMS, List.of(FIRST.batchId()))));
            assertEquals(booksByTerm(SECOND_FREQUENCIES),
                    booksByTerm(design.postings(GENERATION).postings(GENERATION, TERMS, List.of(SECOND.batchId()))));
            assertEquals(booksByTerm(merged(FIRST_FREQUENCIES, SECOND_FREQUENCIES)),
                    booksByTerm(design.postings(GENERATION).postings(GENERATION, TERMS, List.of(FIRST.batchId(), SECOND.batchId()))));
        }
    }

    @ParameterizedTest
    @MethodSource("designs")
    void readsBackTheMetadataOfEveryBookAsItWasWritten(DesignUnderTest designUnderTest) throws IOException {
        try (Design design = designUnderTest.open(mongo)) {
            design.publish(FIRST, FIRST_BOOKS, FIRST_FREQUENCIES);
            design.publish(SECOND, SECOND_BOOKS, SECOND_FREQUENCIES);
            List<BookMetadata> books = Stream.concat(FIRST_BOOKS.stream(), SECOND_BOOKS.stream()).toList();
            List<Integer> bookIds = books.stream().map(BookMetadata::bookId).toList();

            assertEquals(books.stream().map(IndexContractTest::result).collect(Collectors.toSet()),
                    Set.copyOf(design.metadata(GENERATION).results(GENERATION, bookIds)));
            assertEquals(books.stream().map(IndexContractTest::details).map(Optional::of).toList(),
                    bookIds.stream().map(bookId -> design.metadata(GENERATION).bookDetails(GENERATION, bookId)).toList());
            assertEquals(books.stream().collect(Collectors.toMap(BookMetadata::bookId, IndexContractTest::filter)),
                    design.filters(GENERATION, bookIds));
            assertEquals(Optional.empty(), design.metadata(GENERATION).bookDetails(GENERATION, UNWRITTEN_BOOK));
        }
    }

    @ParameterizedTest
    @MethodSource("designs")
    void answersNoPartOfAPageWithABookWithoutMetadata(DesignUnderTest designUnderTest) throws IOException {
        try (Design design = designUnderTest.open(mongo)) {
            design.publish(FIRST, FIRST_BOOKS, FIRST_FREQUENCIES);

            ProblemException unavailable = assertThrows(ProblemException.class,
                    () -> design.metadata(GENERATION).results(GENERATION, List.of(1342, UNWRITTEN_BOOK)));

            assertEquals(ProblemCode.DEPENDENCY_UNAVAILABLE, unavailable.code());
        }
    }

    @ParameterizedTest
    @MethodSource("designs")
    void readsBackTheSameWhenABatchIsWrittenTwice(DesignUnderTest designUnderTest) throws IOException {
        try (Design design = designUnderTest.open(mongo)) {
            design.publish(FIRST, FIRST_BOOKS, FIRST_FREQUENCIES);
            design.publish(FIRST, FIRST_BOOKS, FIRST_FREQUENCIES);

            assertEquals(written(FIRST_FREQUENCIES), byTerm(design.postings(GENERATION).postings(GENERATION, TERMS, List.of(FIRST.batchId()))));
            assertEquals(FIRST_BOOKS.stream().map(IndexContractTest::result).collect(Collectors.toSet()),
                    Set.copyOf(design.metadata(GENERATION).results(GENERATION, FIRST_BOOKS.stream().map(BookMetadata::bookId).toList())));
        }
    }

    @ParameterizedTest
    @MethodSource("designs")
    void readsEachGenerationApartFromTheOther(DesignUnderTest designUnderTest) throws IOException {
        try (Design design = designUnderTest.open(mongo)) {
            design.publish(FIRST, FIRST_BOOKS, FIRST_FREQUENCIES);
            design.publish(REBUILT, SECOND_BOOKS, SECOND_FREQUENCIES);

            assertEquals(Map.of(), booksByTerm(design.postings(GENERATION).postings(GENERATION, TERMS, List.of(REBUILT.batchId()))));
            assertEquals(booksByTerm(SECOND_FREQUENCIES),
                    booksByTerm(design.postings(NEXT_GENERATION).postings(NEXT_GENERATION, TERMS, List.of(REBUILT.batchId()))));
            assertEquals(Optional.empty(), design.metadata(GENERATION).bookDetails(GENERATION, 2600));
            assertEquals(Optional.of(details(SECOND_BOOKS.getFirst())), design.metadata(NEXT_GENERATION).bookDetails(NEXT_GENERATION, 2600));
            assertEquals(Optional.empty(), design.metadata(NEXT_GENERATION).bookDetails(NEXT_GENERATION, 1342));
        }
    }

    private static Map<String, TermPostings> written(Map<Integer, Map<String, Integer>> frequencies) {
        return BatchPostings.of(frequencies).stream()
                .collect(Collectors.toMap(posting -> posting.term(),
                        posting -> new TermPostings(posting.term(), posting.bookIds(), posting.tfs())));
    }

    private static Map<String, TermPostings> byTerm(List<TermPostings> postings) {
        return postings.stream().collect(Collectors.toMap(TermPostings::term, posting -> posting));
    }

    private static Map<String, Map<Integer, Integer>> booksByTerm(Map<Integer, Map<String, Integer>> frequencies) {
        return booksByTerm(BatchPostings.of(frequencies).stream()
                .map(posting -> new TermPostings(posting.term(), posting.bookIds(), posting.tfs()))
                .toList());
    }

    private static Map<String, Map<Integer, Integer>> booksByTerm(List<TermPostings> postings) {
        Map<String, Map<Integer, Integer>> booksByTerm = new TreeMap<>();
        postings.forEach(posting -> {
            Map<Integer, Integer> books = booksByTerm.computeIfAbsent(posting.term(), term -> new TreeMap<>());
            for (int position = 0; position < posting.bookIds().size(); position++) {
                books.merge(posting.bookIds().get(position), posting.tfs().get(position), Integer::sum);
            }
        });
        return booksByTerm;
    }

    private static Map<Integer, Map<String, Integer>> merged(Map<Integer, Map<String, Integer>> first,
                                                            Map<Integer, Map<String, Integer>> second) {
        Map<Integer, Map<String, Integer>> merged = new HashMap<>(first);
        merged.putAll(second);
        return merged;
    }

    private static SearchResult result(BookMetadata book) {
        return new SearchResult(book.bookId(), book.title(), book.author(), firstLanguage(book), book.year());
    }

    private static BookDetails details(BookMetadata book) {
        return new BookDetails(book.bookId(), book.title(), book.author(), firstLanguage(book), book.languages(),
                book.year(), book.originalYear());
    }

    private static BookFilter filter(BookMetadata book) {
        return new BookFilter(book.authorTerms(), book.languages(), book.year());
    }

    private static String firstLanguage(BookMetadata book) {
        return book.languages().stream().findFirst().orElse(null);
    }

    @FunctionalInterface
    private interface DesignUnderTest {
        Design open(TemporaryMongoDatabase mongo) throws IOException;
    }

    /** One design's writer and readers over the same store, with what its {@code query} does when a batch is published. */
    private interface Design extends AutoCloseable {

        IndexWriter writer();

        /** The postings reader of a search instance whose state is on the generation. */
        PostingsReader postings(int generation);

        /** The metadata reader of a search instance whose state is on the generation. */
        MetadataReader metadata(int generation);

        /** The filter fields of the books, as this design's {@code query} reads them into its state. */
        Map<Integer, BookFilter> filters(int generation, List<Integer> bookIds);

        /** What {@code query} does once the batch is published, before any search reads it. */
        void load(Batch batch, List<Integer> bookIds);

        /** Writes the batch as {@code IndexBatchCommand} does, its metadata first, and loads it once it is published. */
        default void publish(Batch batch, List<BookMetadata> books, Map<Integer, Map<String, Integer>> frequencies) {
            writer().writeMetadata(batch.generation(), books);
            writer().writePostings(batch, BatchPostings.of(frequencies));
            load(batch, books.stream().map(BookMetadata::bookId).sorted(Comparator.naturalOrder()).toList());
        }

        @Override
        void close();
    }

    /** Design {@code local}: MongoDB written by the indexer, and the in-memory copy loaded from it by {@code query}. */
    private static final class LocalDesign implements Design {

        private final MongoIndexWriter writer;
        private final MongoBatchLoader loader;
        private final Map<Integer, LocalIndexCopy> copies = new ConcurrentHashMap<>();
        private final Map<Integer, Map<Integer, BookFilter>> filters = new ConcurrentHashMap<>();

        LocalDesign(TemporaryMongoDatabase mongo) {
            this.writer = new MongoIndexWriter(MongoDatabases.database(mongo.uri()));
            this.loader = new MongoBatchLoader(MongoDatabases.database(mongo.uri()));
        }

        @Override
        public IndexWriter writer() {
            return writer;
        }

        @Override
        public PostingsReader postings(int generation) {
            return new LocalPostingsReader(() -> Optional.of(copy(generation)), READER);
        }

        @Override
        public MetadataReader metadata(int generation) {
            return new LocalMetadataReader(() -> Optional.of(copy(generation)));
        }

        @Override
        public Map<Integer, BookFilter> filters(int generation, List<Integer> bookIds) {
            Map<Integer, BookFilter> ofGeneration = filters.getOrDefault(generation, Map.of());
            return bookIds.stream().collect(Collectors.toMap(bookId -> bookId, ofGeneration::get));
        }

        @Override
        public void load(Batch batch, List<Integer> bookIds) {
            BatchSegment segment = loader.load(batch.generation(), batch.batchId(), bookIds);
            copies.merge(batch.generation(), LocalIndexCopy.empty(batch.generation()).withBatches(Map.of(batch.batchId(), segment)),
                    (current, added) -> current.withBatches(added.segments()));
            filters.computeIfAbsent(batch.generation(), generation -> new ConcurrentHashMap<>()).putAll(segment.filters());
        }

        @Override
        public void close() {
            copies.clear();
        }

        private LocalIndexCopy copy(int generation) {
            return copies.getOrDefault(generation, LocalIndexCopy.empty(generation));
        }
    }

    /** Design {@code grid}: the indexer writes through the first member and {@code query} reads through the second. */
    private static final class GridDesign implements Design {

        private final TwoMembers members;
        private final GridIndexWriter writer;
        private final GridMetadataReader metadata;

        GridDesign() throws IOException {
            this.members = TwoMembers.start(Map.of("TARANTINO_INDEX_DESIGN", "grid"));
            this.writer = new GridIndexWriter(members::first);
            this.metadata = new GridMetadataReader(members::second, PEER_TIMEOUT);
        }

        @Override
        public IndexWriter writer() {
            return writer;
        }

        @Override
        public PostingsReader postings(int generation) {
            return new GridPostingsReader(members::second, PEER_TIMEOUT);
        }

        @Override
        public MetadataReader metadata(int generation) {
            return metadata;
        }

        @Override
        public Map<Integer, BookFilter> filters(int generation, List<Integer> bookIds) {
            return metadata.filters(generation, bookIds);
        }

        @Override
        public void load(Batch batch, List<Integer> bookIds) {
        }

        @Override
        public void close() {
            members.close();
        }
    }
}
