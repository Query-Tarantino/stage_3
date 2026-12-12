package org.ulpgc.tarantino.bench.oracle;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.bench.corpus.Sha256;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import org.ulpgc.tarantino.common.terms.Tokenizer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OracleTest {

    private static final Map<Integer, String> BODIES = Map.of(
            1, "Whale whale sea captain.",
            2, "Whale sea sea captain.",
            3, "Whale captain ship.",
            4, "Love captain.",
            5, "Sea love zephyr.",
            6, "Love zephyr quixotic.");
    private static final OracleWorkload WORKLOAD = new OracleWorkload(List.of(1, 2, 3, 4, 5, 6), Set.of(1, 2, 3, 4),
            Set.of(5, 6), Set.of(1, 2), List.of("whale", "pyromaniac"));

    @TempDir
    Path expected;

    private final ExpectedResults results = new Oracle(new Tokenizer(Set.of()), BODIES::get).compute(WORKLOAD);

    @Test
    void answersEachQueryOverTheCorpusEachTrancheAndTheSample() {
        assertEquals(List.of(new ExpectedAnswer("whale", 3, List.of(1, 2, 3)), new ExpectedAnswer("pyromaniac", 0, List.of())),
                results.corpusQueries());
        assertEquals(results.corpusQueries(), results.tranche1Queries());
        assertEquals(new ExpectedAnswer("whale", 2, List.of(1, 2)), results.sampleQueries().getFirst());
    }

    @Test
    void takesAsProbesTheTermsInThreeToFiftyBooksOfTranche1AndNoneOfTranche2ByTheirSha256() {
        List<String> byDigest = List.of("whale", "captain").stream()
                .sorted(Comparator.comparing((String term) -> Sha256.hex(term.getBytes(StandardCharsets.UTF_8))))
                .toList();
        Map<String, ExpectedAnswer> answers = Map.of("whale", new ExpectedAnswer("whale", 3, List.of(1, 2, 3)),
                "captain", new ExpectedAnswer("captain", 4, List.of(1, 2, 3, 4)));

        assertEquals(byDigest.stream().map(answers::get).toList(), results.probes());
    }

    @Test
    void givesEachBookOfTranche2ItsTermInTheFewestBooksOfTheCorpus() {
        assertEquals(new TreeMap<>(Map.of(5, new BookTerm("zephyr", 2), 6, new BookTerm("quixotic", 1))), results.bookTerms());
    }

    @Test
    void writesTheFiveFilesInTheShapesChecksAndFreshnessRead() throws IOException {
        results.writeTo(expected);

        JsonNode corpus = TarantinoJson.mapper().readTree(Files.readString(expected.resolve(ExpectedResults.CORPUS_QUERIES)));
        JsonNode bookTerms = TarantinoJson.mapper().readTree(Files.readString(expected.resolve(ExpectedResults.BOOK_TERMS)));
        assertEquals("[1,2,3]", corpus.path("queries").get(0).path("book_ids").toString());
        assertEquals(3, corpus.path("queries").get(0).path("total").asInt());
        assertEquals("{\"term\":\"zephyr\",\"books\":2}", bookTerms.path("5").toString());
        assertEquals(List.of(ExpectedResults.BOOK_TERMS, ExpectedResults.CORPUS_QUERIES, ExpectedResults.PROBES,
                ExpectedResults.SAMPLE_QUERIES, ExpectedResults.TRANCHE1_QUERIES), fileNames());
    }

    private List<String> fileNames() throws IOException {
        try (var files = Files.list(expected)) {
            return files.map(file -> file.getFileName().toString()).sorted().toList();
        }
    }
}
