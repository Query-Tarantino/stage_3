package org.ulpgc.tarantino.bench.integrity;

import org.ulpgc.tarantino.bench.coordination.TransitionLine;
import org.ulpgc.tarantino.bench.held.HeldWork;
import org.ulpgc.tarantino.bench.integrity.WorkReport.HeldOutcome;
import org.ulpgc.tarantino.bench.integrity.WorkReport.MissingIndexUpdate;
import org.ulpgc.tarantino.bench.logs.WorkerTransition;
import org.ulpgc.tarantino.common.model.BatchStatus;
import org.ulpgc.tarantino.common.model.BookStatus;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The work checks of {@code bench integrity} (SPEC §8.5), from the transition lines of the run on the operator machine's
 * clock. A run that never recovered has every acknowledgement in its logs checked.
 */
final class WorkCheck {

    static final String FINISHED_BY_OWNER = "finished_by_owner";
    static final String TAKEN_OVER = "taken_over";
    static final String RETRIED_BY_OWNER = "retried_by_owner";
    static final String UNFINISHED = "unfinished";

    private static final String DOWNLOADING = BookStatus.DOWNLOADING.name();
    private static final String DOWNLOADED = BookStatus.DOWNLOADED.name();
    private static final String INDEXING = BookStatus.INDEXING.name();
    private static final String PUBLISHED = BookStatus.PUBLISHED.name();
    private static final String WRITING = BatchStatus.WRITING.name();

    private final List<WorkerTransition> transitions;
    private final WorkReads reads;

    WorkCheck(List<WorkerTransition> transitions, WorkReads reads) {
        this.transitions = transitions;
        this.reads = reads;
    }

    WorkReport check(Instant recoveredAt, Optional<HeldWork> held, List<Integer> duplicated, List<String> stale) {
        Predicate<WorkerTransition> acknowledged = line -> recoveredAt == null || line.at().isBefore(recoveredAt);
        return WorkReport.of(recoveredAt, missingDocuments(acknowledged), missingIndexUpdates(acknowledged), duplicated, stale,
                held.map(this::outcomes).orElse(List.of()));
    }

    private List<Integer> missingDocuments(Predicate<WorkerTransition> acknowledged) {
        Set<Integer> downloaded = transitions.stream()
                .filter(line -> line.isBookLine() && line.transition().moves(DOWNLOADING, DOWNLOADED))
                .filter(acknowledged)
                .map(line -> Integer.valueOf(line.transition().id()))
                .collect(Collectors.toCollection(TreeSet::new));
        Map<Integer, String> statuses = reads.statusesOf(downloaded);
        return downloaded.stream().filter(bookId -> !MongoIntegrityReads.WITH_DOCUMENTS.contains(statuses.get(bookId))).toList();
    }

    private List<MissingIndexUpdate> missingIndexUpdates(Predicate<WorkerTransition> acknowledged) {
        Map<Integer, Set<String>> publishedByGeneration = transitions.stream()
                .filter(line -> line.isBatchLine() && line.transition().generation() != null && line.transition().moves(WRITING, PUBLISHED))
                .filter(acknowledged)
                .collect(Collectors.groupingBy(line -> line.transition().generation(), Collectors.mapping(line -> line.transition().id(),
                        Collectors.toCollection(TreeSet::new))));
        return publishedByGeneration.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .flatMap(generation -> missingOf(generation.getKey(), generation.getValue()))
                .toList();
    }

    private Stream<MissingIndexUpdate> missingOf(int generation, Set<String> batchIds) {
        Map<String, List<Integer>> booksByBatch = reads.bookIdsOfBatches(generation, batchIds);
        Map<Integer, String> statuses = reads.statusesOf(booksByBatch.values().stream().flatMap(List::stream).collect(Collectors.toSet()));
        return batchIds.stream()
                .map(batchId -> Optional.ofNullable(booksByBatch.get(batchId))
                        .map(books -> new MissingIndexUpdate(batchId, generation, true,
                                books.stream().filter(bookId -> !PUBLISHED.equals(statuses.get(bookId))).sorted().toList()))
                        .orElseGet(() -> new MissingIndexUpdate(batchId, generation, false, List.of())))
                .filter(update -> !update.batchFound() || !update.booksNotPublished().isEmpty());
    }

    private List<HeldOutcome> outcomes(HeldWork held) {
        Stream<HeldOutcome> books = held.books().stream().map(book -> outcome(TransitionLine.BOOK, String.valueOf(book.bookId()), book.owner(),
                held.heldAt(), line -> line.isBookLine() && line.transition().id().equals(String.valueOf(book.bookId())),
                line -> line.transition().moves(DOWNLOADING, DOWNLOADED), line -> line.movesTo(DOWNLOADING)));
        Stream<HeldOutcome> batches = held.batches().stream().map(batch -> {
            Set<String> bookIds = batch.bookIds().stream().map(String::valueOf).collect(Collectors.toSet());
            return outcome(TransitionLine.BATCH, batch.batchId(), batch.owner(), held.heldAt(),
                    line -> line.isBatchLine() && line.transition().id().equals(batch.batchId())
                            || line.isBookLine() && bookIds.contains(line.transition().id()) && !batch.batchId().equals(line.transition().batchId()),
                    line -> line.isBatchLine() && line.transition().moves(WRITING, PUBLISHED),
                    line -> line.isBookLine() && line.movesTo(INDEXING));
        });
        return Stream.concat(books, batches).toList();
    }

    private HeldOutcome outcome(String entity, String id, String owner, Instant heldAt, Predicate<WorkerTransition> about,
                                Predicate<WorkerTransition> finishes, Predicate<WorkerTransition> claimsAgain) {
        Function<WorkerTransition, String> claimant = line -> line.worker().equals(owner) ? RETRIED_BY_OWNER : TAKEN_OVER;
        return transitions.stream()
                .filter(line -> !line.at().isBefore(heldAt))
                .filter(about)
                .filter(finishes.or(claimsAgain))
                .findFirst()
                .map(line -> new HeldOutcome(entity, id, owner, finishes.test(line) && line.worker().equals(owner) ? FINISHED_BY_OWNER : claimant.apply(line), line.worker(), line.at()))
                .orElseGet(() -> new HeldOutcome(entity, id, owner, UNFINISHED, null, null));
    }
}
