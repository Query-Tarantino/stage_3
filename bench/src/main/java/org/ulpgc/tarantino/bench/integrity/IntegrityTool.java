package org.ulpgc.tarantino.bench.integrity;

import org.ulpgc.tarantino.common.config.ToolEnvironment;
import com.mongodb.client.MongoDatabase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.corpus.CorpusChecksums;
import org.ulpgc.tarantino.bench.integrity.HttpInstances.IndexStatus;
import org.ulpgc.tarantino.bench.integrity.IndexReport.BookNotServed;
import org.ulpgc.tarantino.bench.recovery.Pause;
import org.ulpgc.tarantino.bench.run.PhaseTimeout;
import org.ulpgc.tarantino.common.config.IndexDesign;
import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.config.TarantinoService;
import org.ulpgc.tarantino.common.model.WorkerAddress;
import org.ulpgc.tarantino.common.mongo.IndexState;
import org.ulpgc.tarantino.common.mongo.MongoDatabases;
import org.ulpgc.tarantino.common.mongo.WorkerRegistry;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * {@code bench integrity <run dir>} (SPEC §8.5): reads MongoDB of {@code TARANTINO_MONGO_URI}, the internal routes of
 * every alive worker and {@code workload/documents.sha256}, writes the documents, states and index checks into
 * {@code integrity.json}, and exits 1 when it lists any data loss; with {@code work}, adds the work checks to it once the
 * run's logs are collected ({@link IntegrityWork}).
 */
public final class IntegrityTool {

    static final String DOCUMENT_DIGESTS = "documents.sha256";

    private static final Logger LOGGER = LoggerFactory.getLogger(IntegrityTool.class);
    private static final int CLEAN = 0;
    private static final int DATA_LOSS_OR_FAILURE = 1;
    private static final int WRONG_USAGE = 2;

    private IntegrityTool() {
    }

    public static int run(List<String> args) {
        boolean work = args.size() == 2 && args.get(1).equals(IntegrityWork.WORK);
        if (args.size() != 1 && !work) {
            LOGGER.error("Usage: bench integrity <run dir> [{}]", IntegrityWork.WORK);
            return WRONG_USAGE;
        }
        TarantinoConfig config = TarantinoConfig.fromEnvironment(TarantinoService.CONTROL);
        if (work) {
            return IntegrityWork.run(Path.of(args.getFirst()), new MongoIntegrityReads(MongoDatabases.database(config.mongoUri())));
        }
        try (HttpClient client = HttpClient.newHttpClient()) {
            IntegrityReport report = check(config, MongoDatabases.database(config.mongoUri()), client, Clock.systemUTC(),
                    PhaseTimeout.from(ToolEnvironment.current()));
            Path file = report.writeTo(Path.of(args.getFirst()));
            LOGGER.info("Integrity of generation {}: {} books ok, data loss {}; saved in {}", report.generation(),
                    report.documents().ok(), report.dataLoss(), file);
            return report.dataLoss() ? DATA_LOSS_OR_FAILURE : CLEAN;
        } catch (RuntimeException e) {
            LOGGER.error("Could not check the integrity: {}", e.getMessage());
            return DATA_LOSS_OR_FAILURE;
        }
    }

    static IntegrityReport check(TarantinoConfig config, MongoDatabase database, HttpClient client, Clock clock,
                                 Duration phaseTimeout) {
        List<WorkerAddress> alive = new WorkerRegistry(database).alive(config.workerTimeout());
        WorkerRequests requests = new WorkerRequests(client, config.peerTimeout());
        MongoIntegrityReads reads = new MongoIntegrityReads(database);
        int generation = new IndexState(database).currentGeneration();
        HttpInstances instances = new HttpInstances(requests);
        GridSettlement settlement = new GridSettlement(instances, clock, Pause.ofThread(), phaseTimeout);
        return IntegrityReport.of(clock.instant(), generation, documents(config, alive, requests, reads),
                StatesReport.of(reads, generation), index(alive, instances, settlement, reads, generation));
    }

    private static DocumentsReport documents(TarantinoConfig config, List<WorkerAddress> alive, WorkerRequests requests,
                                             MongoIntegrityReads reads) {
        long aliveNodes = alive.stream().map(WorkerAddress::node).distinct().count();
        int copiesAsked = (int) Math.min(config.documentReplicas(), aliveNodes);
        return new DocumentsCheck(new HttpNodeDigests(alive, requests), expectedDigests(config.workload().resolve(DOCUMENT_DIGESTS)),
                copiesAsked).check(reads.booksWithDocuments());
    }

    private static IndexReport index(List<WorkerAddress> alive, HttpInstances instances, GridSettlement settlement,
                                     MongoIntegrityReads reads, int generation) {
        IndexStatus status = instances.indexStatus(alive);
        if (status.design() == IndexDesign.GRID) {
            settlement.await(alive, status.indexVersion());
        }
        List<InstanceIndex> reported = alive.stream().map(worker -> instances.instance(worker, status.design())).toList();
        Set<String> ready = reported.stream().filter(InstanceIndex::ready).map(InstanceIndex::workerId).collect(Collectors.toSet());
        List<Integer> publishedBooks = reads.publishedBooks();
        List<BookNotServed> booksNotServed = alive.stream()
                .filter(worker -> ready.contains(worker.workerId()))
                .flatMap(worker -> instances.booksNotServed(worker, publishedBooks).stream())
                .toList();
        return new IndexCheck(status.design(), status.indexVersion(), reads.publishedTotals(generation)).check(reported, booksNotServed);
    }

    private static Map<Integer, String> expectedDigests(Path file) {
        try {
            return CorpusChecksums.parse(Files.readString(file)).sha256ByBookId();
        } catch (IOException e) {
            throw new UncheckedIOException("No " + file + ": generate it with bench corpus documents", e);
        }
    }
}
