package org.ulpgc.tarantino.bench.oracle;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OracleToolTest {

    private static final String HEADER = "Title: A book\r\n*** START OF THE PROJECT GUTENBERG EBOOK A BOOK ***\r\n";
    private static final String FOOTER = "\r\n*** END OF THE PROJECT GUTENBERG EBOOK A BOOK ***\r\nLicense whale whale whale";
    private static final Map<Integer, String> BODIES = Map.of(1, "Whale whale sea.", 2, "Whale the sea sea.", 3, "Love sea.");

    @TempDir
    Path directory;

    @Test
    void writesTheFiveFilesFromTheBodiesOfTheCache() throws IOException {
        Path cache = cache(BODIES);
        Path workload = workload();

        int exit = OracleTool.run(List.of(cache.toString(), workload.toString()));

        assertEquals(OracleTool.DONE, exit);
        JsonNode whale = TarantinoJson.mapper().readTree(workload.resolve("expected/corpus-queries.json").toFile()).get("queries").get(0);
        assertEquals("whale", whale.get("query").asText());
        assertEquals(2, whale.get("total").asInt());
        assertEquals(List.of(1, 2), StreamSupport.stream(whale.get("book_ids").spliterator(), false).map(JsonNode::asInt).toList());
        List.of("corpus-queries.json", "tranche1-queries.json", "sample-queries.json", "probes.json", "book-terms.json")
                .forEach(file -> assertTrue(Files.isRegularFile(workload.resolve("expected").resolve(file)), file));
    }

    @Test
    void stopsOnABookOfTheCorpusWithoutMarkers() throws IOException {
        Path cache = cache(BODIES);
        Files.writeString(cache.resolve("3.txt"), "Love sea.");
        Path workload = workload();

        assertThrows(IllegalStateException.class, () -> OracleTool.run(List.of(cache.toString(), workload.toString())));
    }

    @Test
    void refusesWrongArguments() {
        assertEquals(OracleTool.WRONG_USAGE, OracleTool.run(List.of(directory.toString())));
    }

    private Path cache(Map<Integer, String> bodies) throws IOException {
        Path cache = Files.createDirectories(directory.resolve("cache"));
        for (Map.Entry<Integer, String> book : bodies.entrySet()) {
            Files.writeString(cache.resolve(book.getKey() + ".txt"), HEADER + book.getValue() + FOOTER);
        }
        return cache;
    }

    private Path workload() throws IOException {
        Path workload = Files.createDirectories(directory.resolve("workload"));
        Files.writeString(workload.resolve("corpus.sha256"), "1 a\n2 b\n3 c\n");
        Files.writeString(workload.resolve("tranche1_ids.txt"), "1\n2\n");
        Files.writeString(workload.resolve("tranche2_ids.txt"), "3\n");
        Files.writeString(workload.resolve("sample_ids.txt"), "1\n");
        Files.writeString(workload.resolve("queries.txt"), "frequent: whale\nrare: love\n");
        Files.writeString(workload.resolve(OracleTool.STOPWORDS), "the\n");
        return workload;
    }
}
