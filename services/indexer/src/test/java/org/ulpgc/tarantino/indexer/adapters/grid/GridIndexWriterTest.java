package org.ulpgc.tarantino.indexer.adapters.grid;

import com.hazelcast.map.IMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.common.grid.GridBookMetadata;
import org.ulpgc.tarantino.common.grid.GridContracts;
import org.ulpgc.tarantino.common.grid.PostingKey;
import org.ulpgc.tarantino.common.grid.PostingSegment;
import org.ulpgc.tarantino.common.hazelcast.TwoMembers;
import org.ulpgc.tarantino.indexer.model.batch.Batch;
import org.ulpgc.tarantino.indexer.model.book.BookMetadata;
import org.ulpgc.tarantino.indexer.model.terms.TermPostings;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GridIndexWriterTest {

    private static final Batch FIRST = new Batch("6716f0c2a1b2c3d4e5f60718", "claim", 1);
    private static final Batch SECOND = new Batch("6716f0c2a1b2c3d4e5f60719", "claim", 1);
    private static final List<TermPostings> FIRST_POSTINGS = List.of(
            new TermPostings("pride", List.of(84, 1342), List.of(6, 55)),
            new TermPostings("prejudice", List.of(1342), List.of(12)));

    private TwoMembers members;
    private GridIndexWriter writer;

    @BeforeEach
    void start() throws IOException {
        members = TwoMembers.start(Map.of("TARANTINO_INDEX_DESIGN", "grid"));
        writer = new GridIndexWriter(members::first);
    }

    @AfterEach
    void stop() {
        members.close();
    }

    @Test
    void putsEachTermOfABatchUnderItsKeyForEveryMemberToRead() {
        writer.writePostings(FIRST, FIRST_POSTINGS);
        writer.writePostings(SECOND, List.of(new TermPostings("pride", List.of(2600), List.of(30))));

        IMap<PostingKey, PostingSegment> postings = members.second().getMap(GridContracts.postings(1));
        assertEquals(3, postings.size());
        assertEquals(new PostingSegment(new int[]{84, 1342}, new int[]{6, 55}), postings.get(new PostingKey("pride", FIRST.batchId())));
        assertEquals(new PostingSegment(new int[]{1342}, new int[]{12}), postings.get(new PostingKey("prejudice", FIRST.batchId())));
        assertEquals(new PostingSegment(new int[]{2600}, new int[]{30}), postings.get(new PostingKey("pride", SECOND.batchId())));
    }

    @Test
    void writingABatchAgainPutsTheSameEntries() {
        writer.writePostings(FIRST, FIRST_POSTINGS);
        Map<PostingKey, PostingSegment> once = Map.copyOf(members.second().<PostingKey, PostingSegment>getMap(GridContracts.postings(1)));

        writer.writePostings(FIRST, FIRST_POSTINGS);

        assertEquals(once, Map.copyOf(members.second().<PostingKey, PostingSegment>getMap(GridContracts.postings(1))));
    }

    @Test
    void putsTheMetadataOfEachBookByItsIdInTheMapOfItsGeneration() {
        writer.writeMetadata(2, List.of(new BookMetadata(1342, "Pride and Prejudice", "Jane Austen", List.of("jane", "austen"),
                List.of("en"), List.of("English"), 1998, null)));

        IMap<Integer, GridBookMetadata> metadata = members.second().getMap(GridContracts.metadata(2));
        assertEquals(new GridBookMetadata(1342, "Pride and Prejudice", "Jane Austen", List.of("jane", "austen"), List.of("en"),
                List.of("English"), 1998, null), metadata.get(1342));
        assertEquals(0, members.second().getMap(GridContracts.metadata(1)).size());
    }
}
