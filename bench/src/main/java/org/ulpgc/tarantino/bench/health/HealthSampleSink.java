package org.ulpgc.tarantino.bench.health;

import org.ulpgc.tarantino.bench.health.ConsulHealthClient.ConsulQueryException;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

/**
 * Persistence and observation boundary for {@link HealthRecorder}, decoupling Consul data acquisition from the final
 * {@code health.csv} schema until column names and error rows are confirmed by the team.
 */
public interface HealthSampleSink extends AutoCloseable {

    /** One valid Consul poll, preserving the distinction between a valid empty tick ({@code []}) and a poll error. */
    record HealthSnapshot(Instant instant, String serviceName, List<ServiceHealth> instances) {
        public HealthSnapshot {
            serviceName = serviceName == null ? "" : serviceName;
            instances = instances == null ? List.of() : List.copyOf(instances);
        }
    }

    /** One failed Consul poll, exposing error kind and optional HTTP status without crashing the recorder. */
    record HealthPollError(
            Instant instant,
            String serviceName,
            ConsulQueryException.Kind kind,
            Integer httpStatus,
            String message) {
    }

    void onSnapshot(HealthSnapshot snapshot) throws IOException;

    default void onError(HealthPollError error) throws IOException {
    }

    @Override
    default void close() throws IOException {
    }
}
