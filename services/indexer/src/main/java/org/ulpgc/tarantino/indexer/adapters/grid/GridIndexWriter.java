package org.ulpgc.tarantino.indexer.adapters.grid;

import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.IMap;
import org.ulpgc.tarantino.common.grid.GridBookMetadata;
import org.ulpgc.tarantino.common.grid.GridContracts;
import org.ulpgc.tarantino.common.grid.PostingKey;
import org.ulpgc.tarantino.common.grid.PostingSegment;
import org.ulpgc.tarantino.indexer.model.batch.Batch;
import org.ulpgc.tarantino.indexer.model.book.BookMetadata;
import org.ulpgc.tarantino.indexer.model.terms.TermPostings;
import org.ulpgc.tarantino.indexer.ports.IndexWriter;

import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Writes a batch into the maps of its generation in design {@code grid} (SPEC §11.3): the metadata of its books into
 * {@code metadata-g<n>} with one {@code putAll}, and each chunk of its postings into {@code postings-g<n>} with one
 * {@code putAll}, one {@link PostingKey} and {@link PostingSegment} per term. Writing a batch again puts the same
 * entries, and MongoDB only gets the batch's document.
 */
public class GridIndexWriter implements IndexWriter {

    private final Supplier<HazelcastInstance> grid;

    /** {@code grid} gives the worker's member on each use. */
    public GridIndexWriter(Supplier<HazelcastInstance> grid) {
        this.grid = grid;
    }

    @Override
    public void writeMetadata(int generation, List<BookMetadata> books) {
        IMap<Integer, GridBookMetadata> metadata = grid.get().getMap(GridContracts.metadata(generation));
        metadata.putAll(books.stream().collect(Collectors.toMap(BookMetadata::bookId, GridIndexWriter::entry)));
    }

    @Override
    public void writePostings(Batch batch, List<TermPostings> postings) {
        IMap<PostingKey, PostingSegment> segments = grid.get().getMap(GridContracts.postings(batch.generation()));
        segments.putAll(postings.stream().collect(Collectors.toMap(
                posting -> new PostingKey(posting.term(), batch.batchId()), GridIndexWriter::segment)));
    }

    private static GridBookMetadata entry(BookMetadata book) {
        return new GridBookMetadata(book.bookId(), book.title(), book.author(), book.authorTerms(), book.languages(),
                book.languageNames(), book.year(), book.originalYear());
    }

    private static PostingSegment segment(TermPostings posting) {
        return new PostingSegment(ints(posting.bookIds()), ints(posting.tfs()));
    }

    private static int[] ints(List<Integer> values) {
        return values.stream().mapToInt(Integer::intValue).toArray();
    }
}
