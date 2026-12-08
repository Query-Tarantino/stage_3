package org.ulpgc.tarantino.bench.oracle;

import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;

/**
 * The five files of {@code workload/expected/} (SPEC §9). Each query file is {@code {"queries": [{"query", "total",
 * "book_ids"}]}}, as {@code checks equivalence} reads it; {@code probes.json} has the same shape with each probe's first
 * page; {@code book-terms.json} is {@code {"<book_id>": {"term", "books"}}}.
 */
public record ExpectedResults(List<ExpectedAnswer> corpusQueries, List<ExpectedAnswer> tranche1Queries,
                              List<ExpectedAnswer> sampleQueries, List<ExpectedAnswer> probes,
                              SortedMap<Integer, BookTerm> bookTerms) {

    static final String CORPUS_QUERIES = "corpus-queries.json";
    static final String TRANCHE1_QUERIES = "tranche1-queries.json";
    static final String SAMPLE_QUERIES = "sample-queries.json";
    static final String PROBES = "probes.json";
    static final String BOOK_TERMS = "book-terms.json";

    private static final String QUERIES = "queries";

    public void writeTo(Path expected) {
        try {
            Files.createDirectories(expected);
            write(expected.resolve(CORPUS_QUERIES), Map.of(QUERIES, corpusQueries));
            write(expected.resolve(TRANCHE1_QUERIES), Map.of(QUERIES, tranche1Queries));
            write(expected.resolve(SAMPLE_QUERIES), Map.of(QUERIES, sampleQueries));
            write(expected.resolve(PROBES), Map.of(QUERIES, probes));
            write(expected.resolve(BOOK_TERMS), bookTerms);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void write(Path file, Object content) throws IOException {
        Files.writeString(file, TarantinoJson.mapper().writerWithDefaultPrettyPrinter().writeValueAsString(content) + "\n");
    }
}
