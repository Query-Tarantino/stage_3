package org.ulpgc.tarantino.devops.integrationtest.model.recovery;

/** What {@code docker inspect} says of a container that the recovery rows read. */
public record ContainerState(String id, String status, int exitCode, String health, String finishedAt) {

    public boolean exited() {
        return "exited".equals(status);
    }

    public boolean healthyOrExited() {
        return "healthy".equals(health) || exited();
    }
}
