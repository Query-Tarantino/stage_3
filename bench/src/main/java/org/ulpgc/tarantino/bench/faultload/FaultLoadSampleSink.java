package org.ulpgc.tarantino.bench.faultload;

/**
 * Persistence boundary for {@link OpenLoopLoadGenerator}, decoupling open-loop execution from the final
 * {@code load/fault-load.csv.gz} column layout and probe schema (SPEC §8.4 and §9).
 */
public interface FaultLoadSampleSink extends AutoCloseable {

    /** Receives one completed, failed, saturated or cancelled request sample. */
    void onSample(FaultLoadSample sample);

    @Override
    default void close() {
    }
}
