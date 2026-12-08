package org.ulpgc.tarantino.bench.availability;


import org.ulpgc.tarantino.bench.logs.WorkerTransition;
import org.ulpgc.tarantino.bench.fault.LoadRequest;
import org.ulpgc.tarantino.common.model.BatchStatus;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which {@code 200} answers of the load are stale (SPEC §8.4): their index version (§7) is of an older generation, or
 * counts fewer batches than were published in its generation more than {@code TARANTINO_READY_MAX_LAG_SECONDS} before
 * the request was sent. A batch is published at the {@code at} of its {@code WRITING}→{@code PUBLISHED} line, on the
 * operator machine's clock; a generation is older than the newest one with a batch published by then.
 */
final class StaleResponses implements Predicate<LoadRequest> {

    private static final Pattern INDEX_VERSION = Pattern.compile("^g(\\d+)-b(\\d+)-");

    private final List<Publication> publications;
    private final Duration readyMaxLag;

    StaleResponses(List<WorkerTransition> transitions, Duration readyMaxLag) {
        this.publications = transitions.stream()
                .filter(line -> line.isBatchLine() && line.transition().generation() != null
                        && line.transition().moves(BatchStatus.WRITING.name(), BatchStatus.PUBLISHED.name()))
                .map(line -> new Publication(line.transition().generation(), line.at()))
                .toList();
        this.readyMaxLag = readyMaxLag;
    }

    @Override
    public boolean test(LoadRequest request) {
        if (!request.answered() || request.startedAt().isEmpty()) {
            return false;
        }
        Matcher version = INDEX_VERSION.matcher(request.indexVersion());
        if (!version.find()) {
            return false;
        }
        Instant publishedBy = request.startedAt().get().minus(readyMaxLag);
        List<Publication> published = publications.stream().filter(publication -> !publication.at().isAfter(publishedBy)).toList();
        Optional<Integer> newestGeneration = published.stream().map(Publication::generation).max(Integer::compare);
        if (newestGeneration.isEmpty()) {
            return false;
        }
        int generation = Integer.parseInt(version.group(1));
        long batchesInGeneration = published.stream().filter(publication -> publication.generation() == generation).count();
        return generation < newestGeneration.get() || Integer.parseInt(version.group(2)) < batchesInGeneration;
    }

    private record Publication(int generation, Instant at) {
    }
}
