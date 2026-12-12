package org.ulpgc.tarantino.query.ports;

/** The generations whose index maps lost a partition on this worker's member in design {@code grid} (SPEC §11.3). */
public interface PartitionLosses {

    boolean any();

    boolean lost(int generation);

    /** Forgets the generations before {@code currentGeneration}: a member stops being degraded once its state moves on. */
    void forgetBefore(int currentGeneration);
}
