package org.ulpgc.tarantino.query.ports;

import java.util.Set;

/** Health and degradation signals of the embedded Hazelcast member in design {@code grid} (SPEC §11.3 and §12.2). */
public interface GridHealth {

    GridHealth NONE = new GridHealth() {
        @Override
        public boolean enabled() {
            return false;
        }

        @Override
        public boolean joined() {
            return true;
        }

        @Override
        public boolean clusterSafe() {
            return true;
        }

        @Override
        public boolean partitionLost(int generation) {
            return false;
        }

        @Override
        public boolean metadataComplete(int generation, Set<Integer> publishedBookIds) {
            return true;
        }
    };

    boolean enabled();

    boolean joined();

    boolean clusterSafe();

    boolean partitionLost(int generation);

    boolean metadataComplete(int generation, Set<Integer> publishedBookIds);

    /** Removes any listeners or resources registered by this health monitor when {@code QueryRole.stop()} completes. */
    default void close() {
    }
}
