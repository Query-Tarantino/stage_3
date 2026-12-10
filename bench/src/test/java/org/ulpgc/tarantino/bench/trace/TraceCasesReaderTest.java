package org.ulpgc.tarantino.bench.trace;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TraceCasesReaderTest {

    @Test
    void readsValidFourCanonicalCasesAndUncountedCleanupFromExplicitFileIncludingUtf8Bom(@TempDir Path tempDir)
            throws IOException {
        String json = "\uFEFF" + """
                {
                  "cases": [
                    {
                      "kind": "join",
                      "repetition": 1,
                      "counted": true,
                      "instance": "n4-w1",
                      "endpoint": "10.0.0.14:7000",
                      "command_at": "2026-12-08T10:00:00Z",
                      "health_ok_at": "2026-12-08T10:00:01.250Z",
                      "ready_ok_at": "2026-12-08T10:00:02.500Z",
                      "rejoin_command_at": null,
                      "window_end_at": "2026-12-08T10:00:09.000Z"
                    },
                    {
                      "kind": "leave",
                      "repetition": 1,
                      "counted": true,
                      "instance": "n3-w1",
                      "endpoint": null,
                      "command_at": "2026-12-08T10:00:10.000Z"
                    },
                    {
                      "kind": "recover",
                      "repetition": 1,
                      "counted": true,
                      "instance": "n3-w1",
                      "command_at": "2026-12-08T10:00:20.000Z",
                      "health_ok_at": "2026-12-08T10:00:21.000Z",
                      "ready_ok_at": null,
                      "window_end_at": null
                    },
                    {
                      "kind": "role_move",
                      "repetition": 1,
                      "counted": true,
                      "instance": "n2-w1",
                      "command_at": "2026-12-08T10:00:30.000Z",
                      "rejoin_command_at": "2026-12-08T10:00:35.000Z",
                      "ready_ok_at": "2026-12-08T10:00:36.500Z",
                      "window_end_at": "2026-12-08T10:00:45.000Z"
                    },
                    {
                      "kind": "leave",
                      "repetition": 1,
                      "counted": false,
                      "instance": "n4-w1",
                      "command_at": "2026-12-08T10:00:50.000Z",
                      "window_end_at": "2026-12-08T10:00:58.000Z"
                    }
                  ]
                }
                """;
        Path file = tempDir.resolve(TraceCasesReader.FILE_NAME);
        Files.writeString(file, json, StandardCharsets.UTF_8);

        List<TraceCaseInput> cases = TraceCasesReader.read(file);

        assertEquals(5, cases.size());

        TraceCaseInput join = cases.get(0);
        assertEquals(TraceCaseInput.CaseKind.JOIN, join.kind());
        assertEquals(1, join.repetition());
        assertTrue(join.counted());
        assertEquals("n4-w1", join.instance());
        assertEquals(Optional.of("10.0.0.14:7000"), join.endpoint());
        assertEquals(Instant.parse("2026-12-08T10:00:00Z"), join.commandAt());
        assertEquals(Optional.of(Instant.parse("2026-12-08T10:00:01.250Z")), join.healthOkAt());
        assertEquals(Optional.of(Instant.parse("2026-12-08T10:00:02.500Z")), join.readyOkAt());
        assertEquals(Optional.empty(), join.rejoinCommandAt());
        assertEquals(Optional.of(Instant.parse("2026-12-08T10:00:09.000Z")), join.windowEndAt());

        TraceCaseInput leave = cases.get(1);
        assertEquals(TraceCaseInput.CaseKind.LEAVE, leave.kind());
        assertTrue(leave.counted());
        assertEquals("n3-w1", leave.instance());
        assertEquals(Optional.empty(), leave.endpoint());
        assertEquals(Optional.empty(), leave.healthOkAt());
        assertEquals(Optional.empty(), leave.readyOkAt());
        assertEquals(Optional.empty(), leave.rejoinCommandAt());
        assertEquals(Optional.empty(), leave.windowEndAt());

        TraceCaseInput recover = cases.get(2);
        assertEquals(TraceCaseInput.CaseKind.RECOVER, recover.kind());
        assertEquals(Optional.empty(), recover.endpoint());
        assertEquals(Optional.of(Instant.parse("2026-12-08T10:00:21.000Z")), recover.healthOkAt());
        assertEquals(Optional.empty(), recover.readyOkAt());

        TraceCaseInput roleMove = cases.get(3);
        assertEquals(TraceCaseInput.CaseKind.ROLE_MOVE, roleMove.kind());
        assertEquals(Optional.empty(), roleMove.healthOkAt());
        assertEquals(Optional.of(Instant.parse("2026-12-08T10:00:35.000Z")), roleMove.rejoinCommandAt());
        assertEquals(Optional.of(Instant.parse("2026-12-08T10:00:36.500Z")), roleMove.readyOkAt());

        TraceCaseInput cleanup = cases.get(4);
        assertEquals(TraceCaseInput.CaseKind.LEAVE, cleanup.kind());
        assertEquals(1, cleanup.repetition());
        assertFalse(cleanup.counted());
        assertEquals("n4-w1", cleanup.instance());
    }

    @Test
    void acceptsEqualTemporalBoundariesAndRoleMoveWithoutRejoinCommand() throws IOException {
        String json = """
                {
                  "cases": [
                    {
                      "kind": "join",
                      "repetition": 1,
                      "counted": true,
                      "instance": "n4-w1",
                      "command_at": "2026-12-08T10:00:00Z",
                      "health_ok_at": "2026-12-08T10:00:00Z",
                      "ready_ok_at": "2026-12-08T10:00:00Z",
                      "window_end_at": "2026-12-08T10:00:00Z"
                    },
                    {
                      "kind": "role_move",
                      "repetition": 1,
                      "counted": true,
                      "instance": "n2-w1",
                      "command_at": "2026-12-08T10:00:10Z",
                      "rejoin_command_at": "2026-12-08T10:00:10Z",
                      "ready_ok_at": "2026-12-08T10:00:10Z",
                      "window_end_at": "2026-12-08T10:00:10Z"
                    },
                    {
                      "kind": "role_move",
                      "repetition": 2,
                      "counted": true,
                      "instance": "n2-w1",
                      "command_at": "2026-12-08T10:01:00Z",
                      "rejoin_command_at": null,
                      "ready_ok_at": null,
                      "window_end_at": "2026-12-08T10:01:30Z"
                    }
                  ]
                }
                """;

        List<TraceCaseInput> cases = TraceCasesReader.parse(json);

        assertEquals(3, cases.size());
        assertEquals(Optional.of(Instant.parse("2026-12-08T10:00:00Z")), cases.get(0).windowEndAt());
        assertEquals(Optional.of(Instant.parse("2026-12-08T10:00:10Z")), cases.get(1).readyOkAt());
        assertEquals(Optional.empty(), cases.get(2).rejoinCommandAt());
    }

    @Test
    void preservesMultipleRepetitionsAndOrderIncludingPerRepetitionCleanup() throws IOException {
        String json = """
                {
                  "cases": [
                    { "kind": "join", "repetition": 1, "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:00:00Z" },
                    { "kind": "leave", "repetition": 1, "counted": false, "instance": "n4-w1", "command_at": "2026-12-08T10:01:00Z" },
                    { "kind": "join", "repetition": 2, "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:02:00Z" },
                    { "kind": "leave", "repetition": 2, "counted": false, "instance": "n4-w1", "command_at": "2026-12-08T10:03:00Z" },
                    { "kind": "join", "repetition": 3, "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:04:00Z" },
                    { "kind": "leave", "repetition": 3, "counted": false, "instance": "n4-w1", "command_at": "2026-12-08T10:05:00Z" }
                  ]
                }
                """;

        List<TraceCaseInput> cases = TraceCasesReader.parse(json);

        assertEquals(6, cases.size());
        assertEquals(List.of(1, 1, 2, 2, 3, 3), cases.stream().map(TraceCaseInput::repetition).toList());
        assertEquals(List.of(true, false, true, false, true, false), cases.stream().map(TraceCaseInput::counted).toList());
        assertThrows(UnsupportedOperationException.class, () -> cases.add(cases.getFirst()));
    }

    @Test
    void ignoresUnknownExtraFieldsPerSpecFormatConvention() throws IOException {
        String json = """
                {
                  "schema_version": 1,
                  "run_id": "20261208-100000-routing-trace-local-0e8c13c",
                  "design": "local",
                  "cases": [
                    {
                      "kind": "join",
                      "repetition": 1,
                      "counted": true,
                      "instance": "n4-w1",
                      "command_at": "2026-12-08T10:00:00Z",
                      "command": "start-process.sh n4 worker",
                      "notes": "extra metadata ignored per SPEC 4.1"
                    }
                  ]
                }
                """;

        List<TraceCaseInput> cases = TraceCasesReader.parse(json);

        assertEquals(1, cases.size());
        assertEquals(TraceCaseInput.CaseKind.JOIN, cases.getFirst().kind());
        assertEquals("n4-w1", cases.getFirst().instance());
    }

    @Test
    void rejectsTrailingTokensConcatenatedDocumentsAndDuplicateKeysWithoutMutatingMapper() throws IOException {
        ObjectMapper shared = TarantinoJson.mapper();
        boolean trailingBefore = shared.isEnabled(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        boolean duplicateBefore = shared.isEnabled(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

        String valid = """
                { "cases": [{ "kind": "join", "repetition": 1, "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:00:00Z" }] }
                """;
        assertEquals(1, TraceCasesReader.parse(valid).size());

        assertThrows(JsonProcessingException.class, () -> TraceCasesReader.parse(valid + " trailing"));
        assertThrows(JsonProcessingException.class, () -> TraceCasesReader.parse(valid + valid));

        String duplicateCaseKey = """
                {
                  "cases": [
                    {
                      "kind": "join",
                      "kind": "leave",
                      "repetition": 1,
                      "counted": true,
                      "instance": "n4-w1",
                      "command_at": "2026-12-08T10:00:00Z"
                    }
                  ]
                }
                """;
        assertThrows(JsonProcessingException.class, () -> TraceCasesReader.parse(duplicateCaseKey));

        String duplicateRootKey = """
                {
                  "cases": [
                    { "kind": "join", "repetition": 1, "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:00:00Z" }
                  ],
                  "cases": [
                    { "kind": "leave", "repetition": 1, "counted": true, "instance": "n3-w1", "command_at": "2026-12-08T10:00:10Z" }
                  ]
                }
                """;
        assertThrows(JsonProcessingException.class, () -> TraceCasesReader.parse(duplicateRootKey));

        assertEquals(trailingBefore, shared.isEnabled(DeserializationFeature.FAIL_ON_TRAILING_TOKENS));
        assertEquals(duplicateBefore, shared.isEnabled(JsonParser.Feature.STRICT_DUPLICATE_DETECTION));
    }

    @Test
    void supportsCustomObjectMapperOverloadsWithoutMutatingSuppliedMapper(@TempDir Path tempDir) throws IOException {
        ObjectMapper custom = new ObjectMapper();
        assertFalse(custom.isEnabled(DeserializationFeature.FAIL_ON_TRAILING_TOKENS));
        assertFalse(custom.isEnabled(JsonParser.Feature.STRICT_DUPLICATE_DETECTION));

        String valid = """
                { "cases": [{ "kind": "join", "repetition": 1, "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:00:00Z" }] }
                """;
        Path file = tempDir.resolve(TraceCasesReader.FILE_NAME);
        Files.writeString(file, valid, StandardCharsets.UTF_8);

        assertEquals(1, TraceCasesReader.read(file, custom).size());
        assertEquals(1, TraceCasesReader.parse(valid, custom).size());
        assertThrows(JsonProcessingException.class, () -> TraceCasesReader.parse(valid + "{}", custom));

        assertFalse(custom.isEnabled(DeserializationFeature.FAIL_ON_TRAILING_TOKENS));
        assertFalse(custom.isEnabled(JsonParser.Feature.STRICT_DUPLICATE_DETECTION));
    }

    @Test
    void acceptsValidIpv4HostnameAndIpv6EndpointsAndRejectsInvalidEndpoints() throws IOException {
        String valid = """
                {
                  "cases": [
                    { "kind": "join", "repetition": 1, "counted": true, "instance": "n1-w1", "endpoint": "10.0.0.14:7000", "command_at": "2026-12-08T10:00:00Z" },
                    { "kind": "leave", "repetition": 1, "counted": true, "instance": "n2-w1", "endpoint": "worker-1:7000", "command_at": "2026-12-08T10:00:10Z" },
                    { "kind": "recover", "repetition": 1, "counted": true, "instance": "n3-w1", "endpoint": "n4.lab:7000", "command_at": "2026-12-08T10:00:20Z" },
                    { "kind": "role_move", "repetition": 1, "counted": true, "instance": "n4-w1", "endpoint": "[::1]:7000", "command_at": "2026-12-08T10:00:30Z" },
                    { "kind": "leave", "repetition": 1, "counted": false, "instance": "n4-w1", "endpoint": null, "command_at": "2026-12-08T10:00:40Z" },
                    { "kind": "leave", "repetition": 1, "counted": false, "instance": "n4-w1", "command_at": "2026-12-08T10:00:50Z" }
                  ]
                }
                """;
        List<TraceCaseInput> parsed = TraceCasesReader.parse(valid);
        assertEquals(Optional.of("10.0.0.14:7000"), parsed.get(0).endpoint());
        assertEquals(Optional.of("worker-1:7000"), parsed.get(1).endpoint());
        assertEquals(Optional.of("n4.lab:7000"), parsed.get(2).endpoint());
        assertEquals(Optional.of("[::1]:7000"), parsed.get(3).endpoint());
        assertEquals(Optional.empty(), parsed.get(4).endpoint());
        assertEquals(Optional.empty(), parsed.get(5).endpoint());

        List<String> invalidEndpoints = List.of(
                "",
                "   ",
                " 10.0.0.14:7000 ",
                "10.0.0.14 7000",
                ":7000",
                "10.0.0.14",
                "http://10.0.0.14:7000",
                "10.0.0.14:7000/search",
                "10.0.0.14:7000?q=love",
                "10.0.0.14:7000#frag",
                "user@10.0.0.14:7000",
                "10.0.0.14:0",
                "10.0.0.14:-1",
                "10.0.0.14:abc",
                "10.0.0.14:65536",
                "10.0.0.14:99999",
                "10.0.0.14:07000",
                "::1:7000",
                "[worker-1]:7000",
                "[::1]",
                "10.0.0.14:7000:8000");
        for (String endpoint : invalidEndpoints) {
            String payload = "{ \"cases\": [{ \"kind\": \"join\", \"repetition\": 1, \"counted\": true, "
                    + "\"instance\": \"n4-w1\", \"endpoint\": \"" + endpoint
                    + "\", \"command_at\": \"2026-12-08T10:00:00Z\" }] }";
            assertErrorContains("cases[0].endpoint", payload);
        }
    }

    @Test
    void propagatesMissingFileDirectoryNullArgumentsAndMalformedJsonErrors(@TempDir Path tempDir) {
        assertThrows(NoSuchFileException.class, () -> TraceCasesReader.read(tempDir.resolve("missing.json")));
        assertThrows(IOException.class, () -> TraceCasesReader.read(tempDir));
        assertThrows(NullPointerException.class, () -> TraceCasesReader.read(null));
        assertThrows(NullPointerException.class, () -> TraceCasesReader.read(tempDir.resolve("x.json"), null));
        assertThrows(NullPointerException.class, () -> TraceCasesReader.parse(null));
        assertThrows(NullPointerException.class, () -> TraceCasesReader.parse("{}", null));

        assertThrows(JsonProcessingException.class, () -> TraceCasesReader.parse("{\"cases\": ["));
        assertThrows(IllegalArgumentException.class, () -> TraceCasesReader.parse(""));
        assertThrows(IllegalArgumentException.class, () -> TraceCasesReader.parse("\uFEFF"));
        assertThrows(IllegalArgumentException.class, () -> TraceCasesReader.parse("[]"));
        assertThrows(IllegalArgumentException.class, () -> TraceCasesReader.parse("null"));

        Path invalidFile = tempDir.resolve(TraceCasesReader.FILE_NAME);
        try {
            Files.writeString(
                    invalidFile,
                    "{ \"cases\": [{ \"kind\": \"join\", \"repetition\": 0, \"counted\": true, \"instance\": \"n4-w1\", \"command_at\": \"2026-12-08T10:00:00Z\" }] }",
                    StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        IllegalArgumentException fileError = assertThrows(
                IllegalArgumentException.class,
                () -> TraceCasesReader.read(invalidFile));
        assertTrue(fileError.getMessage().contains(invalidFile.toString()));
        assertTrue(fileError.getMessage().contains("cases[0].repetition"));
    }

    @Test
    void rejectsMissingOrNullRequiredFieldsAndEmptyCasesArray() {
        assertErrorContains("missing required field 'cases'", "{}");
        assertErrorContains("missing required field 'cases'", "{\"cases\": null}");
        assertErrorContains("must not be empty", "{\"cases\": []}");

        assertErrorContains("cases[0].kind", """
                { "cases": [{ "repetition": 1, "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:00:00Z" }] }
                """);
        assertErrorContains("cases[0].kind", """
                { "cases": [{ "kind": null, "repetition": 1, "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:00:00Z" }] }
                """);
        assertErrorContains("cases[0].repetition", """
                { "cases": [{ "kind": "join", "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:00:00Z" }] }
                """);
        assertErrorContains("cases[0].repetition", """
                { "cases": [{ "kind": "join", "repetition": null, "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:00:00Z" }] }
                """);
        assertErrorContains("cases[0].counted", """
                { "cases": [{ "kind": "join", "repetition": 1, "instance": "n4-w1", "command_at": "2026-12-08T10:00:00Z" }] }
                """);
        assertErrorContains("cases[0].counted", """
                { "cases": [{ "kind": "join", "repetition": 1, "counted": null, "instance": "n4-w1", "command_at": "2026-12-08T10:00:00Z" }] }
                """);
        assertErrorContains("cases[0].instance", """
                { "cases": [{ "kind": "join", "repetition": 1, "counted": true, "command_at": "2026-12-08T10:00:00Z" }] }
                """);
        assertErrorContains("cases[0].instance", """
                { "cases": [{ "kind": "join", "repetition": 1, "counted": true, "instance": null, "command_at": "2026-12-08T10:00:00Z" }] }
                """);
        assertErrorContains("cases[0].command_at", """
                { "cases": [{ "kind": "join", "repetition": 1, "counted": true, "instance": "n4-w1" }] }
                """);
        assertErrorContains("cases[0].command_at", """
                { "cases": [{ "kind": "join", "repetition": 1, "counted": true, "instance": "n4-w1", "command_at": null }] }
                """);
    }

    @Test
    void rejectsWrongJsonTypesWithoutSilentCoercion() {
        assertErrorContains("must be a JSON array", "{\"cases\": {}}");
        assertErrorContains("cases[0] must be a JSON object", "{\"cases\": [\"join\"]}");

        assertErrorContains("cases[0].kind", """
                { "cases": [{ "kind": 1, "repetition": 1, "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:00:00Z" }] }
                """);
        assertErrorContains("cases[0].repetition", """
                { "cases": [{ "kind": "join", "repetition": "1", "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:00:00Z" }] }
                """);
        assertErrorContains("cases[0].repetition", """
                { "cases": [{ "kind": "join", "repetition": 1.0, "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:00:00Z" }] }
                """);
        assertErrorContains("cases[0].repetition", """
                { "cases": [{ "kind": "join", "repetition": 1.5, "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:00:00Z" }] }
                """);
        assertErrorContains("cases[0].repetition", """
                { "cases": [{ "kind": "join", "repetition": 3000000000, "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:00:00Z" }] }
                """);
        assertErrorContains("cases[0].counted", """
                { "cases": [{ "kind": "join", "repetition": 1, "counted": "true", "instance": "n4-w1", "command_at": "2026-12-08T10:00:00Z" }] }
                """);
        assertErrorContains("cases[0].counted", """
                { "cases": [{ "kind": "join", "repetition": 1, "counted": 1, "instance": "n4-w1", "command_at": "2026-12-08T10:00:00Z" }] }
                """);
        assertErrorContains("cases[0].instance", """
                { "cases": [{ "kind": "join", "repetition": 1, "counted": true, "instance": 42, "command_at": "2026-12-08T10:00:00Z" }] }
                """);
        assertErrorContains("cases[0].endpoint", """
                { "cases": [{ "kind": "join", "repetition": 1, "counted": true, "instance": "n4-w1", "endpoint": 7000, "command_at": "2026-12-08T10:00:00Z" }] }
                """);
        assertErrorContains("cases[0].command_at", """
                { "cases": [{ "kind": "join", "repetition": 1, "counted": true, "instance": "n4-w1", "command_at": 1796724000 }] }
                """);
        assertErrorContains("cases[0].ready_ok_at", """
                { "cases": [{ "kind": "join", "repetition": 1, "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:00:00Z", "ready_ok_at": true }] }
                """);
    }

    @Test
    void rejectsNonCanonicalKindInvalidRepetitionWhitespaceIdentifiersAndInvalidTimestamps() {
        for (String badKind : List.of("JOIN", "JoIn", "ROLE_MOVE", "role-move", " join ", "join ", "rebalance")) {
            String payload = "{ \"cases\": [{ \"kind\": \"" + badKind + "\", \"repetition\": 1, \"counted\": true, "
                    + "\"instance\": \"n4-w1\", \"command_at\": \"2026-12-08T10:00:00Z\" }] }";
            assertErrorContains("cases[0].kind", payload);
        }
        assertErrorContains("cases[0].repetition", """
                { "cases": [{ "kind": "join", "repetition": 0, "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:00:00Z" }] }
                """);
        assertErrorContains("cases[0].repetition", """
                { "cases": [{ "kind": "join", "repetition": -2, "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:00:00Z" }] }
                """);
        assertErrorContains("cases[0].instance", """
                { "cases": [{ "kind": "join", "repetition": 1, "counted": true, "instance": "n4 w1", "command_at": "2026-12-08T10:00:00Z" }] }
                """);
        assertErrorContains("cases[0].instance", """
                { "cases": [{ "kind": "join", "repetition": 1, "counted": true, "instance": " n4-w1 ", "command_at": "2026-12-08T10:00:00Z" }] }
                """);
        assertErrorContains("cases[0].command_at", """
                { "cases": [{ "kind": "join", "repetition": 1, "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:00:00+02:00" }] }
                """);
        assertErrorContains("cases[0].command_at", """
                { "cases": [{ "kind": "join", "repetition": 1, "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:00:00z" }] }
                """);
        assertErrorContains("cases[0].command_at", """
                { "cases": [{ "kind": "join", "repetition": 1, "counted": true, "instance": "n4-w1", "command_at": "not-a-timestamp" }] }
                """);
        assertErrorContains("cases[0].health_ok_at", """
                { "cases": [{ "kind": "join", "repetition": 1, "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:00:00Z", "health_ok_at": "" }] }
                """);
        assertErrorContains("cases[0].window_end_at", """
                { "cases": [{ "kind": "join", "repetition": 1, "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:00:00Z", "window_end_at": "   " }] }
                """);
    }

    @Test
    void rejectsIncoherentCaseKindFieldsAndBrokenTemporalOrdering() {
        assertErrorContains("cases[0].rejoin_command_at", """
                { "cases": [{ "kind": "join", "repetition": 1, "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:00:00Z", "rejoin_command_at": "2026-12-08T10:00:05Z" }] }
                """);
        assertErrorContains("cases[0].health_ok_at", """
                { "cases": [{ "kind": "leave", "repetition": 1, "counted": true, "instance": "n3-w1", "command_at": "2026-12-08T10:00:00Z", "health_ok_at": "2026-12-08T10:00:01Z" }] }
                """);
        assertErrorContains("cases[0].ready_ok_at", """
                { "cases": [{ "kind": "leave", "repetition": 1, "counted": true, "instance": "n3-w1", "command_at": "2026-12-08T10:00:00Z", "ready_ok_at": "2026-12-08T10:00:01Z" }] }
                """);
        assertErrorContains("cases[0].health_ok_at", """
                { "cases": [{ "kind": "role_move", "repetition": 1, "counted": true, "instance": "n2-w1", "command_at": "2026-12-08T10:00:00Z", "health_ok_at": "2026-12-08T10:00:01Z" }] }
                """);
        assertErrorContains("cases[0].window_end_at", """
                { "cases": [{ "kind": "leave", "repetition": 1, "counted": true, "instance": "n3-w1", "command_at": "2026-12-08T10:00:10Z", "window_end_at": "2026-12-08T10:00:09Z" }] }
                """);
        assertErrorContains("cases[0].rejoin_command_at", """
                { "cases": [{ "kind": "role_move", "repetition": 1, "counted": true, "instance": "n2-w1", "command_at": "2026-12-08T10:00:10Z", "rejoin_command_at": "2026-12-08T10:00:05Z" }] }
                """);
        assertErrorContains("cases[0].rejoin_command_at", """
                { "cases": [{ "kind": "role_move", "repetition": 1, "counted": true, "instance": "n2-w1", "command_at": "2026-12-08T10:00:10Z", "rejoin_command_at": "2026-12-08T10:00:20Z", "window_end_at": "2026-12-08T10:00:15Z" }] }
                """);
        assertErrorContains("cases[0].health_ok_at", """
                { "cases": [{ "kind": "join", "repetition": 1, "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:00:10Z", "health_ok_at": "2026-12-08T10:00:09Z" }] }
                """);
        assertErrorContains("cases[0].ready_ok_at", """
                { "cases": [{ "kind": "role_move", "repetition": 1, "counted": true, "instance": "n2-w1", "command_at": "2026-12-08T10:00:10Z", "rejoin_command_at": "2026-12-08T10:00:15Z", "ready_ok_at": "2026-12-08T10:00:14Z" }] }
                """);
        assertErrorContains("cases[0].ready_ok_at", """
                { "cases": [{ "kind": "join", "repetition": 1, "counted": true, "instance": "n4-w1", "command_at": "2026-12-08T10:00:10Z", "ready_ok_at": "2026-12-08T10:00:25Z", "window_end_at": "2026-12-08T10:00:20Z" }] }
                """);
    }

    @Test
    void enforcesCountedUniquenessWhileAllowingDistinctUncountedCleanups() throws IOException {
        String validCoexistence = """
                {
                  "cases": [
                    { "kind": "leave", "repetition": 1, "counted": true, "instance": "n3-w1", "command_at": "2026-12-08T10:00:10Z" },
                    { "kind": "leave", "repetition": 1, "counted": false, "instance": "n3-w1", "command_at": "2026-12-08T10:00:20Z" },
                    { "kind": "leave", "repetition": 1, "counted": false, "instance": "n4-w1", "command_at": "2026-12-08T10:00:50Z" },
                    { "kind": "leave", "repetition": 1, "counted": false, "instance": "n4-w1", "command_at": "2026-12-08T10:01:10Z" }
                  ]
                }
                """;
        List<TraceCaseInput> accepted = TraceCasesReader.parse(validCoexistence);
        assertEquals(4, accepted.size());

        String duplicateCounted = """
                {
                  "cases": [
                    { "kind": "leave", "repetition": 1, "counted": true, "instance": "n3-w1", "command_at": "2026-12-08T10:00:10Z" },
                    { "kind": "leave", "repetition": 1, "counted": false, "instance": "n4-w1", "command_at": "2026-12-08T10:00:50Z" },
                    { "kind": "leave", "repetition": 1, "counted": true, "instance": "n3-w1", "command_at": "2026-12-08T10:01:10Z" }
                  ]
                }
                """;
        IllegalArgumentException countedError = assertThrows(
                IllegalArgumentException.class,
                () -> TraceCasesReader.parse(duplicateCounted));
        assertTrue(countedError.getMessage().contains("cases[2]"));
        assertTrue(countedError.getMessage().contains("cases[0]"));
        assertTrue(countedError.getMessage().contains("n3-w1"));

        String duplicateUncountedExact = """
                {
                  "cases": [
                    { "kind": "leave", "repetition": 1, "counted": false, "instance": "n4-w1", "command_at": "2026-12-08T10:00:50Z" },
                    { "kind": "leave", "repetition": 1, "counted": false, "instance": "n4-w1", "command_at": "2026-12-08T10:00:50Z" }
                  ]
                }
                """;
        IllegalArgumentException uncountedError = assertThrows(
                IllegalArgumentException.class,
                () -> TraceCasesReader.parse(duplicateUncountedExact));
        assertTrue(uncountedError.getMessage().contains("cases[1]"));
        assertTrue(uncountedError.getMessage().contains("cases[0]"));
        assertTrue(uncountedError.getMessage().contains("n4-w1"));
    }

    private static void assertErrorContains(String expectedFragment, String json) {
        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> TraceCasesReader.parse(json));
        assertTrue(
                error.getMessage().contains(expectedFragment),
                "Expected message containing '" + expectedFragment + "', got: " + error.getMessage());
    }
}
