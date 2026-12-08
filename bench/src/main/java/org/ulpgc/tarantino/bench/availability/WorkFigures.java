package org.ulpgc.tarantino.bench.availability;


import org.ulpgc.tarantino.bench.logs.WorkerTransition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.availability.PeriodFigures.Figure;
import org.ulpgc.tarantino.bench.fault.FaultRun;
import org.ulpgc.tarantino.bench.held.HeldWork;
import org.ulpgc.tarantino.common.model.BatchStatus;
import org.ulpgc.tarantino.common.model.BookStatus;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The figures of a fault run that come from the transition lines (SPEC §8.4): how soon a surviving worker claimed the
 * work of {@code held.json}, how much of it was downloaded again or abandoned, and how soon a restored worker claimed
 * work again.
 */
final class WorkFigures {

    static final String TAKEOVER_SECONDS = "takeover_seconds";
    static final String BOOKS_RETRIED = "books_retried";
    static final String BATCHES_ABANDONED = "batches_abandoned";
    static final String REJOIN_WORK_SECONDS = "rejoin_work_seconds";

    private static final Logger LOGGER = LoggerFactory.getLogger(WorkFigures.class);
    private static final String BOOKS = "books";
    private static final String BATCHES = "batches";
    private static final double MILLISECONDS_PER_SECOND = 1000;

    private final List<WorkerTransition> transitions;
    private final FaultRun fault;

    WorkFigures(List<WorkerTransition> transitions, FaultRun fault) {
        this.transitions = transitions;
        this.fault = fault;
    }

    Map<String, Figure> of(Optional<HeldWork> held) {
        Map<String, Figure> figures = new LinkedHashMap<>();
        held.ifPresentOrElse(work -> heldFigures(work, figures),
                () -> LOGGER.warn("The run has no held.json: no {}, {} or {}", TAKEOVER_SECONDS, BOOKS_RETRIED, BATCHES_ABANDONED));
        firstClaim(claim -> fault.stoppedNodes().contains(claim.node()), fault.restoredAt())
                .ifPresentOrElse(at -> figures.put(REJOIN_WORK_SECONDS, seconds(fault.restoredAt(), at)),
                        () -> LOGGER.warn("No worker of {} claimed work after the restore: no {}", fault.stoppedNodes(), REJOIN_WORK_SECONDS));
        return figures;
    }

    private void heldFigures(HeldWork held, Map<String, Figure> figures) {
        Set<String> heldBookIds = heldBookIds(held);
        if (heldBookIds.isEmpty()) {
            LOGGER.warn("held.json holds no book: no {}", TAKEOVER_SECONDS);
        } else {
            firstClaim(claim -> claim.transition().isBook() && heldBookIds.contains(claim.transition().id())
                    && !fault.stoppedNodes().contains(claim.node()), fault.failedAt())
                    .ifPresent(at -> figures.put(TAKEOVER_SECONDS, seconds(fault.failedAt(), at)));
        }
        Set<String> heldDownloads = held.books().stream().map(book -> String.valueOf(book.bookId())).collect(Collectors.toSet());
        figures.put(BOOKS_RETRIED, new Figure(distinctIds(heldDownloads, BookStatus.DOWNLOADING.name(), WorkerTransition::isBookLine), BOOKS));
        Set<String> heldBatches = held.batches().stream().map(HeldWork.HeldBatch::batchId).collect(Collectors.toSet());
        figures.put(BATCHES_ABANDONED, new Figure(distinctIds(heldBatches, BatchStatus.ABANDONED.name(), WorkerTransition::isBatchLine), BATCHES));
    }

    /** The books of {@code held}: its {@code DOWNLOADING} books and the books of its {@code WRITING} batches. */
    static Set<String> heldBookIds(HeldWork held) {
        return Stream.concat(held.books().stream().map(HeldWork.HeldBook::bookId), held.batches().stream().flatMap(batch -> batch.bookIds().stream()))
                .map(String::valueOf).collect(Collectors.toSet());
    }

    private long distinctIds(Set<String> ids, String state, Predicate<WorkerTransition> entity) {
        return transitions.stream()
                .filter(entity)
                .filter(line -> line.movesTo(state) && ids.contains(line.transition().id()) && !line.at().isBefore(fault.failedAt()))
                .map(line -> line.transition().id())
                .distinct()
                .count();
    }

    private Optional<Instant> firstClaim(Predicate<WorkerTransition> whose, Instant from) {
        return transitions.stream()
                .filter(WorkerTransition::isClaim)
                .filter(whose)
                .map(WorkerTransition::at)
                .filter(at -> !at.isBefore(from))
                .findFirst();
    }

    private static Figure seconds(Instant from, Instant to) {
        return new Figure(Duration.between(from, to).toMillis() / MILLISECONDS_PER_SECOND, PeriodFigures.SECONDS);
    }
}
