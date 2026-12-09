package org.ulpgc.tarantino.bench.index;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ulpgc.tarantino.bench.stats.SummaryStats;
import org.ulpgc.tarantino.common.config.TarantinoConfig;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class IndexingToolTest {

    private static final String TRIAL = "design-grid-config-W2-rep-1";
    private static final String TRANSITION = " INFO org.ulpgc.tarantino.common.operations.TransitionLog - transition ";
    private static final Instant START = Instant.parse("2026-12-10T09:00:00Z");
    private static final Instant END = START.plusSeconds(20);
    private static final String MONGO_URI = "mongodb://n1:27017,n2:27017,n3:27017/tarantino?replicaSet=tarantino-rs";

    @Test
    void addsBothMeasuresUnderTheTrialsConfigurationFromTheLogsOfEveryNode(@TempDir Path runDirectory) throws IOException {
        Path logs = runDirectory.resolve("logs").resolve(TRIAL);
        write(logs.resolve("n1").resolve("worker.log"), IntStream.rangeClosed(1, 30)
                .mapToObj(book -> book(book, "DOWNLOADED", "INDEXING", "n1-w1", START.plusSeconds(book % 5))).toList());
        write(logs.resolve("n2").resolve("worker.log"), IntStream.rangeClosed(1, 30)
                .mapToObj(book -> book(book, "INDEXING", "PUBLISHED", "n2-w1", END)).toList());
        Files.writeString(logs.resolve("n2").resolve("worker.log"), batch(END) + System.lineSeparator(),
                StandardOpenOption.APPEND);

        assertEquals(IndexingTool.DONE, IndexingTool.run(runDirectory, TRIAL, () -> 60_000));

        assertEquals(List.of(
                        "metric,configuration,mean,std_dev,ci_95,p50,p95,p99,unit",
                        "index_throughput,\"design=grid,config=W2\",1.50,0.00,0.00,1.50,1.50,1.50,books/s",
                        "index_postings_throughput,\"design=grid,config=W2\",3000.00,0.00,0.00,3000.00,3000.00,3000.00,postings/s"),
                Files.readAllLines(runDirectory.resolve(SummaryStats.FILE_NAME)));
    }

    @Test
    void addsNothingForATrialThatPublishedNoBatch(@TempDir Path runDirectory) throws IOException {
        write(runDirectory.resolve("logs").resolve(TRIAL).resolve("n1").resolve("worker.log"),
                List.of(book(1, "DOWNLOADED", "INDEXING", "n1-w1", START)));

        assertEquals(IndexingTool.FAILED, IndexingTool.run(runDirectory, TRIAL, () -> 60_000));
        assertFalse(Files.exists(runDirectory.resolve(SummaryStats.FILE_NAME)));
    }

    @Test
    void readsOnlyTheMongoUriOfADeploymentOfTheMirror(@TempDir Path runDirectory) throws IOException {
        write(runDirectory.resolve("logs").resolve(TRIAL).resolve("n1").resolve("worker.log"),
                List.of(book(1, "DOWNLOADED", "INDEXING", "n1-w1", START)));
        Map<String, String> mirrorDeployment = Map.of("TARANTINO_CANDIDATES", "mirror", "TARANTINO_MONGO_URI", MONGO_URI);

        assertEquals(MONGO_URI, IndexingTool.mongoUri(mirrorDeployment));
        assertEquals(IndexingTool.FAILED, IndexingTool.run(List.of(runDirectory.toString(), TRIAL), mirrorDeployment));
    }

    @Test
    void takesTheDefaultMongoUriWhenTheVariableIsBlank() {
        assertEquals(TarantinoConfig.DEFAULT_MONGO_URI, IndexingTool.mongoUri(Map.of("TARANTINO_MONGO_URI", " ")));
    }

    @Test
    void refusesSomethingThatIsNotATrial() {
        assertEquals(IndexingTool.WRONG_USAGE, IndexingTool.run(List.of("run", "design-grid")));
        assertEquals(IndexingTool.WRONG_USAGE, IndexingTool.run(List.of("run")));
    }

    private static void write(Path log, List<String> lines) throws IOException {
        Files.createDirectories(log.getParent());
        Files.write(log, lines);
    }

    private static String book(int bookId, String from, String to, String worker, Instant at) {
        return at + TRANSITION + "entity=book id=" + bookId + " from=" + from + " to=" + to
                + " batch_id=b generation=1 enqueued_at=- at=" + at + " worker=" + worker + " node=" + worker.substring(0, 2);
    }

    private static String batch(Instant at) {
        return at + TRANSITION + "entity=batch id=b from=WRITING to=PUBLISHED batch_id=- generation=1 enqueued_at=- at=" + at
                + " worker=n2-w1 node=n2";
    }
}
