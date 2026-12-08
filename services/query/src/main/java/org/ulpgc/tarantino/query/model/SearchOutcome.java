package org.ulpgc.tarantino.query.model;

import java.util.List;

/** Search answer together with the snapshot version and workers that computed it (SPEC §6.3). */
public record SearchOutcome(SearchResponse response, String indexVersion, List<String> computedBy) {

    public SearchOutcome {
        computedBy = computedBy.stream().distinct().sorted().toList();
    }
}
