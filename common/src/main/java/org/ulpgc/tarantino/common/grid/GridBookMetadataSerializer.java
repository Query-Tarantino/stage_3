package org.ulpgc.tarantino.common.grid;

import com.hazelcast.nio.serialization.compact.CompactReader;
import com.hazelcast.nio.serialization.compact.CompactSerializer;
import com.hazelcast.nio.serialization.compact.CompactWriter;

import java.util.List;

/** {@link GridBookMetadata} as compact fields with the snake_case names of a {@code metadata_g<n>} document (SPEC §4.2). */
final class GridBookMetadataSerializer implements CompactSerializer<GridBookMetadata> {

    private static final String BOOK_ID = "book_id";
    private static final String TITLE = "title";
    private static final String AUTHOR = "author";
    private static final String AUTHOR_TERMS = "author_terms";
    private static final String LANGUAGES = "languages";
    private static final String LANGUAGE_NAMES = "language_names";
    private static final String YEAR = "year";
    private static final String ORIGINAL_YEAR = "original_year";

    @Override
    public GridBookMetadata read(CompactReader reader) {
        return new GridBookMetadata(reader.readInt32(BOOK_ID), reader.readString(TITLE), reader.readString(AUTHOR),
                List.of(reader.readArrayOfString(AUTHOR_TERMS)), List.of(reader.readArrayOfString(LANGUAGES)),
                List.of(reader.readArrayOfString(LANGUAGE_NAMES)), reader.readNullableInt32(YEAR),
                reader.readNullableInt32(ORIGINAL_YEAR));
    }

    @Override
    public void write(CompactWriter writer, GridBookMetadata metadata) {
        writer.writeInt32(BOOK_ID, metadata.bookId());
        writer.writeString(TITLE, metadata.title());
        writer.writeString(AUTHOR, metadata.author());
        writer.writeArrayOfString(AUTHOR_TERMS, metadata.authorTerms().toArray(String[]::new));
        writer.writeArrayOfString(LANGUAGES, metadata.languages().toArray(String[]::new));
        writer.writeArrayOfString(LANGUAGE_NAMES, metadata.languageNames().toArray(String[]::new));
        writer.writeNullableInt32(YEAR, metadata.year());
        writer.writeNullableInt32(ORIGINAL_YEAR, metadata.originalYear());
    }

    @Override
    public String getTypeName() {
        return GridBookMetadata.class.getSimpleName();
    }

    @Override
    public Class<GridBookMetadata> getCompactClass() {
        return GridBookMetadata.class;
    }
}
