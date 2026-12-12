package org.ulpgc.tarantino.bench.fault;

import java.time.Instant;
import java.util.Optional;

/** {@code GET /control/status} reports {@code under_replicated} 0 (SPEC §8.4, step 6). */
record ReplicatedDocuments(OperationsApi operations) implements RecoveryCondition {

    @Override
    public Optional<String> unmetAt(Instant now) {
        long underReplicated = operations.underReplicated();
        return underReplicated == 0 ? Optional.empty() : Optional.of(underReplicated + " books are under-replicated");
    }
}
