package org.ulpgc.tarantino.control.ports;

import java.util.OptionalInt;

/** The lease that makes one {@code control} instance the leader (SPEC §4.3 and §5.3). */
public interface LeaderLease {

    /** “Create the leader lease”: an expired lease without a holder if there is none, and nothing if there is one. */
    void create();

    /**
     * “Take or renew the leadership”: the term this instance now leads in, or empty while another holds a live lease or
     * the lease is missing, which it then creates again for the next beat.
     */
    OptionalInt takeOrRenew();

    /** Whether this instance holds the lease and it has not expired by the server's clock. */
    boolean held();
}
