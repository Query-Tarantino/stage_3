package org.ulpgc.tarantino.bench.corpus;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.datalake.BookText;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CorpusToolTest {

    @TempDir
    Path cache;

    @TempDir
    Path workload;

    @TempDir
    Path runDirectory;

    private Path checksums;
    private Path stopwords;

    @BeforeEach
    void fillTheCache() throws IOException {
        Files.writeString(cache.resolve("84.txt"), "Frankenstein, the modern Prometheus");
        Files.writeString(cache.resolve("1342.txt"), "Pride and prejudice");
        checksums = workload.resolve("corpus.sha256");
        stopwords = Files.writeString(workload.resolve("stopwords.txt"), "the\nand\n");
    }

    @Test
    void writesCorpusJsonWhenTheCacheMatchesWhatItGenerated() throws IOException {
        assertEquals(CorpusTool.DONE, CorpusTool.run(List.of("generate", cache.toString(), checksums.toString())));

        assertEquals(CorpusTool.DONE, check());
        assertEquals(CorpusSummary.of(CorpusChecksums.of(new CorpusCache(cache)), 5),
                TarantinoJson.read(Files.readString(runDirectory.resolve(CorpusSummary.FILE_NAME)), CorpusSummary.class));
    }

    @Test
    void stopsWithoutWritingCorpusJsonWhenATextChanged() throws IOException {
        CorpusTool.run(List.of("generate", cache.toString(), checksums.toString()));
        Files.writeString(cache.resolve("1342.txt"), "Pride and prejudice, updated by Gutenberg");

        assertEquals(CorpusTool.CORPUS_DIFFERS, check());
        assertFalse(Files.exists(runDirectory.resolve(CorpusSummary.FILE_NAME)));
    }

    @Test
    void stopsWhenABookIsMissingFromTheCache() throws IOException {
        CorpusTool.run(List.of("generate", cache.toString(), checksums.toString()));
        Files.delete(cache.resolve("84.txt"));

        assertEquals(CorpusTool.CORPUS_DIFFERS, check());
    }

    @Test
    void writesTheDigestOfEachDocumentAsTheCrawlerSplitsIt() throws IOException {
        Files.writeString(cache.resolve("11.txt"), "Alice's Adventures in Wonderland\r\n*** START OF THE PROJECT GUTENBERG EBOOK 11 ***\r\n"
                + "Down the Rabbit-Hole\r\n*** END OF THE PROJECT GUTENBERG EBOOK 11 ***\r\n");
        Path documents = workload.resolve("documents.sha256");

        assertEquals(CorpusTool.DONE, CorpusTool.run(List.of("documents", cache.toString(), documents.toString())));

        String expected = new BookText(11, "Alice's Adventures in Wonderland", "Down the Rabbit-Hole").sha256();
        assertEquals(new CorpusChecksums(Map.of(11, expected)), CorpusChecksums.parse(Files.readString(documents)));
    }

    @Test
    void answersWrongUsageToAnythingElse() {
        assertEquals(CorpusTool.WRONG_USAGE, CorpusTool.run(List.of()));
        assertEquals(CorpusTool.WRONG_USAGE, CorpusTool.run(List.of("check", cache.toString())));
        assertTrue(Files.notExists(checksums));
    }

    private int check() {
        return CorpusTool.run(List.of("check", cache.toString(), checksums.toString(), stopwords.toString(), runDirectory.toString()));
    }
}
