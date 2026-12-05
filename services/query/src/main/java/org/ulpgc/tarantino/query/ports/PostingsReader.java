package org.ulpgc.tarantino.query.ports;

import org.ulpgc.tarantino.query.model.PostingsFetch;
import org.ulpgc.tarantino.query.model.SearchContext;
import org.ulpgc.tarantino.query.model.TermPostings;

import java.util.Collection;
import java.util.List;

/** The postings {@code query} reads for a search in either design (SPEC §7 and §11.1). */
public interface PostingsReader {

    /** The postings of the terms written by the given batches (SPEC §7). */
    List<TermPostings> postings(int generation, Collection<String> terms, Collection<String> batchIds);

    /** Fetches postings with request tracing metadata and returns the workers that computed them (SPEC §4.8 and §6.3). */
    default PostingsFetch fetch(
            int generation,
            Collection<String> terms,
            Collection<String> batchIds,
            SearchContext context) {
        return new PostingsFetch(postings(generation, terms, batchIds), List.of());
    }
}
