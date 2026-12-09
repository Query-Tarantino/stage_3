package org.ulpgc.tarantino.bench.faultload;

/**
 * Persistence boundary for {@link OpenLoopLoadGenerator}, decoupling open-loop execution from the final
 * {@code load/fault-load.csv.gz} column layout and probe schema (SPEC §8.4 and §9).
 */
public interface FaultLoadSampleSink extends AutoCloseable {

    /** Receives one completed, failed, saturated or cancelled request sample. */
    void onSample(FaultLoadSample sample);

    /**
     * Aborts clean finalization when the generator could not drain all scheduled ticks cleanly.
     * Defaults to {@link #close()} for sinks that do not distinguish clean finalization from abort.
     */
    default void abort() {
        close();
    }

    @Override
    default void close() {
    }
}
