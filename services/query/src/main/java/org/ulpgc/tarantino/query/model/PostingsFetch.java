package org.ulpgc.tarantino.query.model;

import java.util.List;

/** Postings fetched for a search together with the workers that computed them (SPEC §6.3 and §11.3). */
public record PostingsFetch(List<TermPostings> postings, List<String> computedBy) {

    public PostingsFetch {
        postings = List.copyOf(postings);
        computedBy = computedBy.stream().distinct().sorted().toList();
    }
}
