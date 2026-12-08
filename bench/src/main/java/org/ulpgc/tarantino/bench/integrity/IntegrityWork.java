package org.ulpgc.tarantino.bench.integrity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.fault.FaultRun;
import org.ulpgc.tarantino.bench.held.HeldWork;
import org.ulpgc.tarantino.bench.logs.NodeLogs;
import org.ulpgc.tarantino.bench.logs.RunNodes;
import org.ulpgc.tarantino.bench.logs.WorkerTransition;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * {@code bench integrity <run dir> work} (SPEC §8.4, step 8, and §8.5): once {@code cluster/collect.sh} has brought back
 * the run's logs, adds the work checks to the {@code integrity.json} of step 7, from the transition lines,
 * {@code held.json}, {@code fault.json} and MongoDB, and recomputes its {@code data_loss}.
 */
final class IntegrityWork {

    static final String WORK = "work";

    private static final Logger LOGGER = LoggerFactory.getLogger(IntegrityWork.class);
    private static final int CLEAN = 0;
    private static final int DATA_LOSS_OR_FAILURE = 1;
    private static final String DATA_LOSS = "data_loss";
    private static final String STATES = "states";
    private static final String IN_TWO_PUBLISHED_BATCHES = "in_two_published_batches";
    private static final String INDEX = "index";
    private static final String STALE = "stale";

    private IntegrityWork() {
    }

    static int run(Path runDirectory, WorkReads reads) {
        Path file = runDirectory.resolve(IntegrityReport.FILE_NAME);
        if (!Files.isRegularFile(file)) {
            LOGGER.error("{} has no {}: run bench integrity {} first", runDirectory, IntegrityReport.FILE_NAME, runDirectory);
            return DATA_LOSS_OR_FAILURE;
        }
        List<String> logLines = NodeLogs.lines(runDirectory);
        if (logLines.isEmpty()) {
            LOGGER.error("{} has no process logs: run cluster/collect.sh {} first", runDirectory, runDirectory);
            return DATA_LOSS_OR_FAILURE;
        }
        ObjectMapper mapper = TarantinoJson.mapper();
        ObjectNode integrity = read(mapper, file);
        WorkReport work = new WorkCheck(WorkerTransition.of(logLines, RunNodes.of(runDirectory)), reads).check(
                FaultRun.read(runDirectory).recoveredAt(), HeldWork.readFrom(runDirectory),
                values(integrity.path(STATES).path(IN_TWO_PUBLISHED_BATCHES)).map(JsonNode::asInt).toList(),
                values(integrity.path(INDEX).path(STALE)).map(JsonNode::asText).toList());
        boolean dataLoss = integrity.path(DATA_LOSS).asBoolean() || work.dataLoss();
        integrity.set(WORK, mapper.valueToTree(work));
        integrity.put(DATA_LOSS, dataLoss);
        write(mapper, file, integrity);
        LOGGER.info("Work of {}: {} documents and {} index updates missing, {} held pieces of work; data loss {}", runDirectory,
                work.missingDocuments().size(), work.missingIndexUpdates().size(), work.held().size(), dataLoss);
        return dataLoss ? DATA_LOSS_OR_FAILURE : CLEAN;
    }

    private static Stream<JsonNode> values(JsonNode array) {
        return StreamSupport.stream(array.spliterator(), false);
    }

    private static ObjectNode read(ObjectMapper mapper, Path file) {
        try {
            return (ObjectNode) mapper.readTree(Files.readString(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void write(ObjectMapper mapper, Path file, ObjectNode integrity) {
        try {
            Files.writeString(file, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(integrity));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
