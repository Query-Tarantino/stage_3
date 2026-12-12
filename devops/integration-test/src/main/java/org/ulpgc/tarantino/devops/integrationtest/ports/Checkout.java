package org.ulpgc.tarantino.devops.integrationtest.ports;

import java.util.List;

/** What the campaign runs from: a clone of the repository or a package of it (SPEC §9, §14.1). */
public interface Checkout {

    /** The full commit its runs name. */
    String commit();

    /** Why its runs could not be official: a commit that is not on {@code origin/dev}, or files that changed. */
    List<String> refusals();

    /** Whether runs of that commit can be summarised with this one's: nothing differs under the paths the cluster runs. */
    boolean sharesCode(String otherCommit);
}
