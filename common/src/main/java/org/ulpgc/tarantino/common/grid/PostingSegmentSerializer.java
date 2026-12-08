package org.ulpgc.tarantino.common.grid;

import com.hazelcast.nio.serialization.compact.CompactReader;
import com.hazelcast.nio.serialization.compact.CompactSerializer;
import com.hazelcast.nio.serialization.compact.CompactWriter;

/** {@link PostingSegment} as compact fields {@code book_ids} and {@code tfs}. */
final class PostingSegmentSerializer implements CompactSerializer<PostingSegment> {

    private static final String BOOK_IDS = "book_ids";
    private static final String TFS = "tfs";

    @Override
    public PostingSegment read(CompactReader reader) {
        return new PostingSegment(reader.readArrayOfInt32(BOOK_IDS), reader.readArrayOfInt32(TFS));
    }

    @Override
    public void write(CompactWriter writer, PostingSegment segment) {
        writer.writeArrayOfInt32(BOOK_IDS, segment.bookIds());
        writer.writeArrayOfInt32(TFS, segment.tfs());
    }

    @Override
    public String getTypeName() {
        return PostingSegment.class.getSimpleName();
    }

    @Override
    public Class<PostingSegment> getCompactClass() {
        return PostingSegment.class;
    }
}
