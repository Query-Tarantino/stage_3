package org.ulpgc.tarantino.common.grid;

import com.hazelcast.nio.serialization.compact.CompactReader;
import com.hazelcast.nio.serialization.compact.CompactSerializer;
import com.hazelcast.nio.serialization.compact.CompactWriter;

/** {@link PostingKey} as compact fields {@code term} and {@code batch_id}, which a predicate names as {@code __key.batch_id}. */
final class PostingKeySerializer implements CompactSerializer<PostingKey> {

    private static final String TERM = "term";
    static final String BATCH_ID = "batch_id";

    @Override
    public PostingKey read(CompactReader reader) {
        return new PostingKey(reader.readString(TERM), reader.readString(BATCH_ID));
    }

    @Override
    public void write(CompactWriter writer, PostingKey key) {
        writer.writeString(TERM, key.term());
        writer.writeString(BATCH_ID, key.batchId());
    }

    @Override
    public String getTypeName() {
        return PostingKey.class.getSimpleName();
    }

    @Override
    public Class<PostingKey> getCompactClass() {
        return PostingKey.class;
    }
}
