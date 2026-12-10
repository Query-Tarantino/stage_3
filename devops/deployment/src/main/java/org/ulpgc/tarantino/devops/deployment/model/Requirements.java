package org.ulpgc.tarantino.devops.deployment.model;

/** What a computer of a group needs, the checks of {@code session.sh start} (SPEC §2.4 and §14.1). */
public record Requirements(long memoryBytes, long diskBytes, int peerPort) {

    public static final long GIB = 1L << 30;
    private static final long WORKER_HEAPS_PER_NODE = 4;
    private static final long DOCKER_DISK_GIB = 20;

    public static Requirements forWorkerHeap(long workerHeapBytes, int peerPort) {
        return new Requirements(WORKER_HEAPS_PER_NODE * workerHeapBytes, DOCKER_DISK_GIB * GIB, peerPort);
    }
}
