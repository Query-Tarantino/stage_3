package org.ulpgc.tarantino.control.commands;

import org.ulpgc.tarantino.control.ports.LeaderLease;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Supplier;

/** A leader lease whose takes or renewals answer, one per beat, what a test scripted: a term, none, or MongoDB down. */
class ScriptedLeaderLease implements LeaderLease {

    private final Deque<Supplier<OptionalInt>> beats = new ArrayDeque<>();

    ScriptedLeaderLease leads(int term) {
        beats.add(() -> OptionalInt.of(term));
        return this;
    }

    ScriptedLeaderLease follows() {
        beats.add(OptionalInt::empty);
        return this;
    }

    ScriptedLeaderLease mongoDown() {
        beats.add(() -> {
            throw new IllegalStateException("MongoDB does not answer");
        });
        return this;
    }

    @Override
    public void create() {
    }

    @Override
    public OptionalInt takeOrRenew() {
        return beats.remove().get();
    }

    @Override
    public boolean held() {
        return true;
    }

    @Override
    public boolean recordReconciliation() {
        return true;
    }

    @Override
    public Optional<Instant> lastReconciliation() {
        return Optional.empty();
    }
}
