package org.ulpgc.tarantino.query.ports;

import org.ulpgc.tarantino.query.model.QueryPlacement.GridPublishedCounts;
import org.ulpgc.tarantino.query.model.QueryPlacement.TermPlacement;
import org.ulpgc.tarantino.query.model.Snapshot;

import java.util.Optional;

/**
 * Reads logical published index counts and term partition ownership from the embedded Hazelcast member in design
 * {@code grid} (SPEC §6.8). Called only at quiet boundaries by {@code GET /internal/placement}.
 */
public interface GridPlacementReader {

    GridPlacementReader NONE = new GridPlacementReader() {
        @Override
        public GridPublishedCounts publishedCounts(Snapshot snapshot) {
            return null;
        }

        @Override
        public Optional<TermPlacement> termPlacement(String term) {
            return Optional.empty();
        }
    };

    GridPublishedCounts publishedCounts(Snapshot snapshot);

    Optional<TermPlacement> termPlacement(String term);
}
