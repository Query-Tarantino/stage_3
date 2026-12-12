package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.ulpgc.tarantino.bench.containers.StatsTool;
import org.ulpgc.tarantino.bench.faultload.FaultLoadTool;
import org.ulpgc.tarantino.bench.health.HealthTool;
import org.ulpgc.tarantino.common.config.ToolEnvironment;
import org.ulpgc.tarantino.devops.core.adapters.ToolConsole;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;
import org.ulpgc.tarantino.devops.integrationtest.ports.BackgroundTools;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.function.BiFunction;

/** {@code bench fault-load} and {@code bench health} on a virtual thread of this JVM, stopped through their latch (SPEC §14.2). */
public final class InProcessBackgroundTools implements BackgroundTools {

    private static final Map<String, BiFunction<List<String>, CountDownLatch, Integer>> TOOLS = Map.of(
            FAULT_LOAD, FaultLoadTool::runUntil,
            HEALTH, HealthTool::runUntil,
            STATS, StatsTool::runUntil);

    @Override
    public Running start(String tool, List<String> arguments, Map<String, String> environment, OperationOutput output) {
        BiFunction<List<String>, CountDownLatch, Integer> entry = TOOLS.get(tool);
        if (entry == null) {
            throw new IllegalArgumentException("No background tool " + tool + ", only " + String.join(" and ", TOOLS.keySet()));
        }
        CountDownLatch stop = new CountDownLatch(1);
        CompletableFuture<Integer> exit = new CompletableFuture<>();
        Thread.ofVirtual().name("bench-" + tool).start(() -> {
            try {
                exit.complete(ToolConsole.into(output, () -> ToolEnvironment.with(environment, () -> entry.apply(arguments, stop))));
            } catch (RuntimeException failure) {
                exit.completeExceptionally(failure);
            }
        });
        return () -> {
            stop.countDown();
            try {
                return exit.get();
            } catch (ExecutionException failure) {
                throw new IllegalStateException("bench " + tool + " failed", failure.getCause());
            }
        };
    }
}
