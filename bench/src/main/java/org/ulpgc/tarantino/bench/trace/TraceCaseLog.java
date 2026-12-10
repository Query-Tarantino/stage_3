package org.ulpgc.tarantino.bench.trace;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * The cases of a routing trace as {@code routing-trace.sh} runs them (SPEC §12.4), in the run's
 * {@code trace-cases.json}: each command opens a case with its instant on the operator machine's clock, and the
 * instants after it go to the last case, {@code window_end_at} among them: where the script ended the case, which no
 * measure uses (see {@link TraceTool}). The file is replaced whole on every change, so a reader never sees half of it.
 */
final class TraceCaseLog {

    static final String HEALTH_OK_AT = TraceCasesReader.FIELD_HEALTH_OK_AT;
    static final String READY_OK_AT = TraceCasesReader.FIELD_READY_OK_AT;
    static final String REJOIN_COMMAND_AT = TraceCasesReader.FIELD_REJOIN_COMMAND_AT;
    static final String WINDOW_END_AT = TraceCasesReader.FIELD_WINDOW_END_AT;
    static final String ENDPOINT = TraceCasesReader.FIELD_ENDPOINT;
    static final String INSTANCE = TraceCasesReader.FIELD_INSTANCE;

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String TEMPORARY_SUFFIX = ".tmp";

    private final Path file;
    private final Clock clock;

    TraceCaseLog(Path runDirectory, Clock clock) {
        this.file = runDirectory.resolve(TraceCasesReader.FILE_NAME);
        this.clock = clock;
    }

    /** Opens a case at this instant, before its command runs. */
    void command(String kind, int repetition, boolean counted, String instance, String endpoint) throws IOException {
        ObjectNode document = document();
        document.withArray(TraceCasesReader.FIELD_CASES).addObject()
                .put(TraceCasesReader.FIELD_KIND, kind)
                .put(TraceCasesReader.FIELD_REPETITION, repetition)
                .put(TraceCasesReader.FIELD_COUNTED, counted)
                .put(TraceCasesReader.FIELD_INSTANCE, instance)
                .put(TraceCasesReader.FIELD_ENDPOINT, endpoint)
                .put(TraceCasesReader.FIELD_COMMAND_AT, clock.instant().toString());
        write(document);
    }

    /** Sets {@code field} of the last case to {@code at}. */
    void mark(String field, Instant at) throws IOException {
        ObjectNode document = document();
        lastCase(document).put(field, at.toString());
        write(document);
    }

    /** Sets {@code field} of the last case to this instant. */
    void markNow(String field) throws IOException {
        mark(field, clock.instant());
    }

    /** {@code field} of the last case, such as its {@link #INSTANCE} or its {@link #ENDPOINT}. */
    Optional<String> lastField(String field) throws IOException {
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        return Optional.ofNullable(lastCase(document()).get(field)).map(JsonNode::asText);
    }

    private ObjectNode document() throws IOException {
        return Files.isRegularFile(file) ? (ObjectNode) MAPPER.readTree(file.toFile()) : MAPPER.createObjectNode();
    }

    private static ObjectNode lastCase(ObjectNode document) {
        ArrayNode cases = document.withArray(TraceCasesReader.FIELD_CASES);
        if (cases.isEmpty()) {
            throw new IllegalStateException(TraceCasesReader.FILE_NAME + " has no case yet: run bench trace command first");
        }
        return (ObjectNode) cases.get(cases.size() - 1);
    }

    private void write(ObjectNode document) throws IOException {
        Path temporary = file.resolveSibling(file.getFileName() + "." + UUID.randomUUID() + TEMPORARY_SUFFIX);
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(temporary.toFile(), document);
        Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }
}
