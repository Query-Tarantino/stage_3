package org.ulpgc.tarantino.indexer.adapters.grid;

import com.hazelcast.cluster.Member;
import com.hazelcast.core.HazelcastInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.common.grid.GridContracts;
import org.ulpgc.tarantino.common.grid.IndexMemoryResult;
import org.ulpgc.tarantino.common.grid.IndexMemoryTask;
import org.ulpgc.tarantino.indexer.ports.IndexFootprint;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * The size of design {@code grid}'s index (SPEC §6.5): the owned and backup entry memory of both maps of a generation
 * that every member reports to an {@link IndexMemoryTask} on {@code tarantino-query}, added up, plus what its batches
 * take in MongoDB. It waits at most {@code TARANTINO_PEER_TIMEOUT_SECONDS} for all of them, and is empty if a member has
 * not answered by then, its task failed or the task could not be submitted.
 */
public class GridFootprint implements IndexFootprint {

    private static final Logger LOGGER = LoggerFactory.getLogger(GridFootprint.class);

    private final Supplier<HazelcastInstance> grid;
    private final Duration wait;
    private final IndexFootprint batches;

    /** {@code grid} gives the worker's member on each use, and {@code batches} measures {@code batches_g<n>}. */
    public GridFootprint(Supplier<HazelcastInstance> grid, Duration wait, IndexFootprint batches) {
        this.grid = grid;
        this.wait = wait;
        this.batches = batches;
    }

    @Override
    public OptionalLong bytes(int generation) {
        OptionalLong gridBytes = gridBytes(generation);
        OptionalLong batchBytes = batches.bytes(generation);
        if (gridBytes.isEmpty() || batchBytes.isEmpty()) {
            return OptionalLong.empty();
        }
        return OptionalLong.of(gridBytes.getAsLong() + batchBytes.getAsLong());
    }

    private OptionalLong gridBytes(int generation) {
        Map<Member, Future<IndexMemoryResult>> answers;
        try {
            answers = grid.get().getExecutorService(GridContracts.EXECUTOR).submitToAllMembers(new IndexMemoryTask(generation));
        } catch (RuntimeException e) {
            LOGGER.warn("Could not ask the members for the size of generation {}: {}", generation, e.getMessage());
            return OptionalLong.empty();
        }
        long deadline = System.nanoTime() + wait.toNanos();
        long total = 0;
        for (Map.Entry<Member, Future<IndexMemoryResult>> answer : answers.entrySet()) {
            Optional<IndexMemoryResult> result = await(answer.getKey(), answer.getValue(), generation, deadline);
            if (result.isEmpty()) {
                return OptionalLong.empty();
            }
            total += result.get().ownedBytes() + result.get().backupBytes();
        }
        return OptionalLong.of(total);
    }

    private static Optional<IndexMemoryResult> await(Member member, Future<IndexMemoryResult> answer, int generation, long deadline) {
        try {
            return Optional.of(answer.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (TimeoutException e) {
            LOGGER.warn("Member {} did not report the size of generation {} in time", member.getAddress(), generation);
            return Optional.empty();
        } catch (ExecutionException e) {
            LOGGER.warn("Member {} failed to report the size of generation {}: {}", member.getAddress(), generation,
                    e.getCause().toString());
            return Optional.empty();
        }
    }
}
