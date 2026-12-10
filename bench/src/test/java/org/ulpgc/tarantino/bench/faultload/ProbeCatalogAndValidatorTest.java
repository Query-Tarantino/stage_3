package org.ulpgc.tarantino.bench.faultload;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProbeCatalogAndValidatorTest {

    private final ProbeResponseValidator validator = new ProbeResponseValidator();

    @Test
    void loadsValidProbesOnceWithoutRereadingDiskPerRequest(@TempDir Path tempDir) throws IOException {
        Path probesFile = tempDir.resolve("probes.json");
        Files.writeString(probesFile, """
                {
                  "queries": [
                    { "query": "whale", "total": 3, "book_ids": [1, 2, 3] },
                    { "query": "captain", "total": 25, "book_ids": [10, 20, 30] }
                  ]
                }
                """);

        ProbeCatalog catalog = ProbeCatalog.load(probesFile);
        Files.delete(probesFile);

        assertEquals(2, catalog.size());
        assertEquals(new ExpectedProbe("whale", 3, List.of(1, 2, 3)), catalog.get(0));
        assertEquals("/documents/whale", catalog.get(0).path());
        assertEquals(new ExpectedProbe("captain", 25, List.of(10, 20, 30)), catalog.get(1));
        assertThrows(UnsupportedOperationException.class, () -> catalog.probes().add(catalog.get(0)));
        assertThrows(UnsupportedOperationException.class, () -> catalog.get(0).bookIds().add(99));

        WorkloadSelector selector = WorkloadSelector.queriesAndProbes(List.of("/documents/love"), catalog);
        assertEquals(catalog.get(0), selector.select(5L).probe().orElseThrow());
        assertEquals(catalog.get(1), selector.select(10L).probe().orElseThrow());
    }

    @Test
    void rejectsInvalidJsonAndIncompleteProbes() {
        assertThrows(IllegalArgumentException.class, () -> ProbeCatalog.parse("{not-valid-json"));
        assertThrows(IllegalArgumentException.class, () -> ProbeCatalog.parse("[]"));
        assertThrows(IllegalArgumentException.class, () -> ProbeCatalog.parse("{}"));
        assertThrows(IllegalArgumentException.class, () -> ProbeCatalog.parse("{\"queries\": []}"));
        assertThrows(IllegalArgumentException.class, () -> ProbeCatalog.parse("{\"queries\": [\"whale\"]}"));
        assertThrows(IllegalArgumentException.class, () -> ProbeCatalog.parse(
                "{\"queries\": [{\"total\": 3, \"book_ids\": [1, 2, 3]}]}"));
        assertThrows(IllegalArgumentException.class, () -> ProbeCatalog.parse(
                "{\"queries\": [{\"query\": \"   \", \"total\": 3, \"book_ids\": [1, 2, 3]}]}"));
        assertThrows(IllegalArgumentException.class, () -> ProbeCatalog.parse(
                "{\"queries\": [{\"query\": \"whale\", \"book_ids\": [1, 2, 3]}]}"));
        assertThrows(IllegalArgumentException.class, () -> ProbeCatalog.parse(
                "{\"queries\": [{\"query\": \"whale\", \"total\": 3}]}"));
        assertThrows(IllegalArgumentException.class, () -> ProbeCatalog.parse(
                "{\"queries\": [{\"query\": \"whale\", \"total\": 3, \"book_ids\": [1, \"bad\"]}]}"));
        assertThrows(IllegalArgumentException.class, () -> ProbeCatalog.parse(
                "{\"queries\": [{\"query\": \"whale\", \"total\": 2, \"book_ids\": [1, 2, 3]}]}"));
        assertThrows(IllegalArgumentException.class, () -> ProbeCatalog.parse(
                "{\"queries\": [{\"query\": \"whale\", \"total\": 1, \"book_ids\": [0]}]}"));
        assertThrows(IllegalArgumentException.class, () -> ProbeCatalog.of(List.of()));
    }

    @Test
    void validatesMatchingAndSemanticallyIncorrectProbeResponses() {
        ExpectedProbe expected = new ExpectedProbe("whale", 3, List.of(1342, 84, 11));

        String matchingBody = """
                {
                  "query": "whale",
                  "filters": {},
                  "total": 3,
                  "offset": 0,
                  "limit": 20,
                  "results": [
                    {"book_id": 1342, "title": "Book A", "author": "Author A", "language": "en", "year": 1851},
                    {"book_id": 84, "title": "Book B", "author": "Author B", "language": "en", "year": 1818},
                    {"book_id": 11, "title": "Book C", "author": "Author C", "language": "en", "year": 1865}
                  ]
                }
                """;
        ProbeValidationResult ok = validator.validate(expected, matchingBody);
        assertTrue(ok.isValid());
        assertFalse(ok.isIncorrect());
        assertEquals(ProbeValidationResult.Status.VALID, ok.status());
        assertEquals(OptionalInt.of(3), ok.actualTotal());
        assertEquals(Optional.of(List.of(1342, 84, 11)), ok.actualBookIds());

        String wrongTotal = """
                {"total": 2, "results": [{"book_id": 1342}, {"book_id": 84}, {"book_id": 11}]}
                """;
        ProbeValidationResult badTotal = validator.validate(expected, wrongTotal);
        assertTrue(badTotal.isIncorrect());
        assertEquals(ProbeValidationResult.Status.INCORRECT_TOTAL, badTotal.status());

        String wrongOrder = """
                {"total": 3, "results": [{"book_id": 84}, {"book_id": 1342}, {"book_id": 11}]}
                """;
        ProbeValidationResult badOrder = validator.validate(expected, wrongOrder);
        assertTrue(badOrder.isIncorrect());
        assertEquals(ProbeValidationResult.Status.INCORRECT_BOOK_IDS, badOrder.status());

        String wrongBoth = """
                {"total": 1, "results": [{"book_id": 1342}]}
                """;
        ProbeValidationResult badBoth = validator.validate(expected, wrongBoth);
        assertTrue(badBoth.isIncorrect());
        assertEquals(ProbeValidationResult.Status.INCORRECT_TOTAL_AND_BOOK_IDS, badBoth.status());

        ProbeValidationResult malformed = validator.validate(expected, "{broken");
        assertTrue(malformed.isIncorrect());
        assertEquals(ProbeValidationResult.Status.INVALID_BODY, malformed.status());

        ProbeValidationResult emptyBody = validator.validate(expected, "  ");
        assertTrue(emptyBody.isIncorrect());
        assertEquals(ProbeValidationResult.Status.INVALID_BODY, emptyBody.status());

        ProbeValidationResult missingResults = validator.validate(expected, "{\"total\": 3}");
        assertTrue(missingResults.isIncorrect());
        assertEquals(ProbeValidationResult.Status.INVALID_BODY, missingResults.status());
    }
}
