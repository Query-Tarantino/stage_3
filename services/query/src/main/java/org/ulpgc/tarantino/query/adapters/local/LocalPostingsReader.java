package org.ulpgc.tarantino.query.adapters.local;

import org.ulpgc.tarantino.common.model.WorkerIdentity;
import org.ulpgc.tarantino.common.operations.TaskLog;
import org.ulpgc.tarantino.query.model.LocalIndexCopy;
import org.ulpgc.tarantino.query.model.PostingsFetch;
import org.ulpgc.tarantino.query.model.QueryNotReadyException;
import org.ulpgc.tarantino.query.model.SearchContext;
import org.ulpgc.tarantino.query.model.TermPostings;
import org.ulpgc.tarantino.query.ports.PostingsReader;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Reads postings strictly from the worker's in-memory {@link LocalIndexCopy} in design {@code local} (SPEC §11.2),
 * writing {@code local-postings} lines when {@code X-Tarantino-Trace: 1} is set (SPEC §4.8).
 */
public class LocalPostingsReader implements PostingsReader {

    private final Supplier<Optional<LocalIndexCopy>> copies;
    private final WorkerIdentity identity;
    private final TaskLog taskLog;

    public LocalPostingsReader(Supplier<Optional<LocalIndexCopy>> copies, WorkerIdentity identity) {
        this(copies, identity, new TaskLog(identity));
    }

    public LocalPostingsReader(Supplier<Optional<LocalIndexCopy>> copies, WorkerIdentity identity, TaskLog taskLog) {
        this.copies = copies;
        this.identity = identity;
        this.taskLog = taskLog;
    }

    @Override
    public LocalPostingsReader pinned(LocalIndexCopy loaded) {
        return new LocalPostingsReader(() -> Optional.of(loaded), identity, taskLog);
    }

    @Override
    public List<TermPostings> postings(int generation, Collection<String> terms, Collection<String> batchIds) {
        return fetch(generation, terms, batchIds, SearchContext.untraced("-")).postings();
    }

    @Override
    public PostingsFetch fetch(
            int generation,
            Collection<String> terms,
            Collection<String> batchIds,
            SearchContext context) {
        LocalIndexCopy copy = copies.get()
                .filter(candidate -> candidate.generation() == generation)
                .orElseThrow(() -> new QueryNotReadyException("local index copy is not loaded for generation " + generation));
        if (!context.trace()) {
            return new PostingsFetch(copy.postings(terms, batchIds), List.of(identity.workerId()));
        }
        List<TermPostings> collected = new ArrayList<>();
        for (String term : terms) {
            long started = System.nanoTime();
            List<TermPostings> termPostings = copy.postings(List.of(term), batchIds);
            long tookMicros = TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - started);
            int postingCount = termPostings.stream().mapToInt(entry -> entry.bookIds().size()).sum();
            taskLog.write(TaskLog.LOCAL_POSTINGS, context.requestId(), term, postingCount, tookMicros);
            collected.addAll(termPostings);
        }
        return new PostingsFetch(collected, List.of(identity.workerId()));
    }
}
