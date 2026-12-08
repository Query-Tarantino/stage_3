package org.ulpgc.tarantino.bench.faultload;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkloadQueryCatalogTest {

    @Test
    void loadsRealRepositoryQueriesTxtWithCategoriesMultiWordAndUtf8() throws IOException {
        Path repoQueries = Path.of("workload/queries.txt");
        if (!Files.exists(repoQueries)) {
            repoQueries = Path.of("../workload/queries.txt");
        }
        assertTrue(Files.exists(repoQueries), "Expected workload/queries.txt in repository");

        WorkloadQueryCatalog catalog = WorkloadQueryCatalog.load(repoQueries);

        assertEquals(30, catalog.size());
        assertEquals("love", catalog.get(0).query());
        assertEquals("/documents/love", catalog.get(0).path());
        assertEquals("ship captain sea voyage", catalog.get(15).query());
        assertEquals("/documents/ship+captain+sea+voyage", catalog.get(15).path());
        assertEquals("cæsar", catalog.get(25).query());
        assertEquals("/documents/c%C3%A6sar", catalog.get(25).path());
        assertEquals("tête", catalog.get(26).query());
        assertEquals("père", catalog.get(27).query());
        assertEquals("façade", catalog.get(28).query());
        assertEquals("manœuvre", catalog.get(29).query());
        assertThrows(UnsupportedOperationException.class, () -> catalog.entries().add(catalog.get(0)));
        assertThrows(UnsupportedOperationException.class, () -> catalog.paths().add("/documents/x"));
    }

    @Test
    void preservesOrderDuplicatesUtf8CommentsBlankLinesAndReadsFileOnce(@TempDir Path tempDir) throws IOException {
        Path file = tempDir.resolve("queries.txt");
        Files.writeString(file, """
                # header comment

                frequent: love
                plain query words
                  # indented comment
                frequent: love
                nonascii: façade   manœuvre

                """, StandardCharsets.UTF_8);

        WorkloadQueryCatalog catalog = WorkloadQueryCatalog.load(file);
        Files.delete(file);

        assertEquals(4, catalog.size());
        assertEquals(List.of("love", "plain query words", "love", "façade   manœuvre"),
                catalog.entries().stream().map(WorkloadQueryCatalog.QueryEntry::query).toList());
        assertEquals(List.of(
                "/documents/love",
                "/documents/plain+query+words",
                "/documents/love",
                "/documents/fa%C3%A7ade+man%C5%93uvre"),
                catalog.paths());

        ProbeCatalog probes = ProbeCatalog.of(List.of(new ExpectedProbe("whale", 3, List.of(1, 2, 3))));
        WorkloadSelector selector = catalog.toSelector(probes);
        assertFalse(selector.select(1L).isProbe());
        assertEquals("/documents/love", selector.select(1L).path());
        assertEquals("/documents/plain+query+words", selector.select(2L).path());
        assertEquals("/documents/love", selector.select(3L).path());
        assertTrue(selector.select(5L).isProbe());
        assertEquals("/documents/whale", selector.select(5L).path());
    }

    @Test
    void rejectsEmptyCommentOnlyMalformedMissingAndUnreadablePaths(@TempDir Path tempDir) throws IOException {
        Path emptyFile = tempDir.resolve("empty.txt");
        Files.writeString(emptyFile, "", StandardCharsets.UTF_8);
        assertThrows(IllegalArgumentException.class, () -> WorkloadQueryCatalog.load(emptyFile));

        Path commentsOnly = tempDir.resolve("comments.txt");
        Files.writeString(commentsOnly, "# only comments\n   \n# second\n", StandardCharsets.UTF_8);
        assertThrows(IllegalArgumentException.class, () -> WorkloadQueryCatalog.load(commentsOnly));

        assertThrows(IllegalArgumentException.class, () -> WorkloadQueryCatalog.parse("frequent:   "));
        assertThrows(IllegalArgumentException.class, () -> WorkloadQueryCatalog.parse(": love"));
        assertThrows(IllegalArgumentException.class, () -> WorkloadQueryCatalog.ofQueries(List.of()));
        assertThrows(IllegalArgumentException.class, () -> WorkloadQueryCatalog.ofQueries(List.of("   ")));

        Path missing = tempDir.resolve("does-not-exist.txt");
        assertThrows(NoSuchFileException.class, () -> WorkloadQueryCatalog.load(missing));

        Path directoryPath = tempDir.resolve("not-a-file");
        Files.createDirectories(directoryPath);
        assertThrows(IOException.class, () -> WorkloadQueryCatalog.load(directoryPath));
    }

    @Test
    void stripsLeadingUtf8BomBeforeCommentOrFirstQuery() {
        WorkloadQueryCatalog withBomComment = WorkloadQueryCatalog.parse("\uFEFF# header\nfrequent: love\n");
        assertEquals(List.of("/documents/love"), withBomComment.paths());

        WorkloadQueryCatalog withBomQuery = WorkloadQueryCatalog.parse("\uFEFFwhale\n");
        assertEquals(List.of("/documents/whale"), withBomQuery.paths());
    }
}
