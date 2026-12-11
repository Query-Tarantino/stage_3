package org.ulpgc.tarantino.devops.core.adapters;

import org.ulpgc.tarantino.devops.core.ports.OperationOutput;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;

/**
 * What a {@code bench} or {@code checks} tool run in the desktop service's JVM prints, line by line into the log of the
 * job that ran it, as the tool's own process wrote it to the script's output (SPEC §14.2). Standard output and error are
 * replaced once; a thread that runs no tool, and started from none, still prints to the console.
 */
public final class ToolConsole {

    private static final InheritableThreadLocal<OperationOutput> JOB = new InheritableThreadLocal<>();
    private static final int NEW_LINE = '\n';
    private static final String CARRIAGE_RETURN = "\r";
    private static boolean installed;

    private ToolConsole() {
    }

    /** Runs the tool with every line it and the threads it starts print going to that output. */
    public static <T> T into(OperationOutput output, Supplier<T> tool) {
        install();
        OperationOutput previous = JOB.get();
        JOB.set(output);
        try {
            return tool.get();
        } finally {
            System.out.flush();
            System.err.flush();
            restore(previous);
        }
    }

    private static void restore(OperationOutput previous) {
        if (previous == null) {
            JOB.remove();
            return;
        }
        JOB.set(previous);
    }

    private static synchronized void install() {
        if (installed) {
            return;
        }
        System.setOut(new PrintStream(new JobLines(System.out), false, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(new JobLines(System.err), false, StandardCharsets.UTF_8));
        installed = true;
    }

    private static final class JobLines extends OutputStream {

        private final PrintStream console;
        private final ThreadLocal<ByteArrayOutputStream> pending = ThreadLocal.withInitial(ByteArrayOutputStream::new);

        JobLines(PrintStream console) {
            this.console = console;
        }

        @Override
        public void write(int value) {
            OperationOutput job = JOB.get();
            if (job == null) {
                console.write(value);
                return;
            }
            if (value != NEW_LINE) {
                pending.get().write(value);
                return;
            }
            job.line(pending.get().toString(StandardCharsets.UTF_8).replace(CARRIAGE_RETURN, ""));
            pending.get().reset();
        }

        @Override
        public void flush() {
            OperationOutput job = JOB.get();
            if (job == null) {
                console.flush();
                return;
            }
            if (pending.get().size() > 0) {
                job.line(pending.get().toString(StandardCharsets.UTF_8));
                pending.get().reset();
            }
        }
    }
}
