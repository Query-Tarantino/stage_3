package org.ulpgc.tarantino.query.ports;

import org.ulpgc.tarantino.query.model.LocalIndexCopy;
import org.ulpgc.tarantino.query.model.PostingsFetch;
import org.ulpgc.tarantino.query.model.SearchContext;
import org.ulpgc.tarantino.query.model.TermPostings;

import java.util.Collection;
import java.util.List;

/**
 * The postings {@code query} reads for a search in either design (SPEC §7 and §11.1). Returns one or more entries per
 * term; callers merge entries by term.
 */
public interface PostingsReader {

    /** One or more posting entries per term written by the given batches; callers merge by term (SPEC §7). */
    List<TermPostings> postings(int generation, Collection<String> terms, Collection<String> batchIds);

    /**
     * Fetches one or more posting entries per term with request tracing metadata and returns the distinct, ascending
     * workers that executed postings tasks (SPEC §4.8 and §6.3).
     */
    default PostingsReader pinned(LocalIndexCopy copy) {
        return this;
    }

    default PostingsFetch fetch(
            int generation,
            Collection<String> terms,
            Collection<String> batchIds,
            SearchContext context) {
        return new PostingsFetch(postings(generation, terms, batchIds), List.of());
    }
}
