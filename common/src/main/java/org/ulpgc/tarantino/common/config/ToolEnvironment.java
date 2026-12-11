package org.ulpgc.tarantino.common.config;

import java.util.Map;
import java.util.concurrent.Callable;

/**
 * The environment a {@code bench} or {@code checks} tool reads: the process's own, or the one a desktop service job gives
 * the tool it runs in its JVM (SPEC §14.2). A tool reads it on the thread that called it, before starting threads of its
 * own.
 */
public final class ToolEnvironment {

    private static final ScopedValue<Map<String, String>> BOUND = ScopedValue.newInstance();

    private ToolEnvironment() {
    }

    public static Map<String, String> current() {
        return BOUND.orElse(System.getenv());
    }

    public static <T> T with(Map<String, String> environment, Callable<T> tool) throws Exception {
        return ScopedValue.where(BOUND, Map.copyOf(environment)).call(tool::call);
    }
}
