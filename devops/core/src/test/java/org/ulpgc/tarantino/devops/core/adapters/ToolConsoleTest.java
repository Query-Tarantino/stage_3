package org.ulpgc.tarantino.devops.core.adapters;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.devops.core.ports.OperationOutput;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ToolConsoleTest {

    private final List<String> jobLog = new CopyOnWriteArrayList<>();
    private final List<String> otherJobLog = new CopyOnWriteArrayList<>();

    @Test
    void sendsWhatTheToolAndItsThreadsPrintToTheJobsLogLineByLine() throws Exception {
        int exit = ToolConsole.into(log(jobLog), () -> {
            System.out.print("waiting for ");
            System.out.println("PUBLISHED 40");
            System.err.println("a book FAILED\r");
            joined(Thread.ofPlatform().start(() -> System.out.println("from the tool's thread")));
            System.out.print("no new line at the end");
            return 3;
        });

        assertEquals(3, exit);
        assertEquals(List.of("waiting for PUBLISHED 40", "a book FAILED", "from the tool's thread", "no new line at the end"), jobLog);
    }

    @Test
    void keepsTwoJobsApartAndLeavesTheRestOfTheServiceOnTheConsole() throws Exception {
        Thread other = Thread.ofVirtual().start(() -> ToolConsole.into(log(otherJobLog), () -> {
            System.out.println("group B");
            return 0;
        }));
        ToolConsole.into(log(jobLog), () -> {
            System.out.println("group A");
            return 0;
        });
        other.join();
        System.out.println("the desktop service itself");

        assertEquals(List.of("group A"), jobLog);
        assertEquals(List.of("group B"), otherJobLog);
    }

    private static void joined(Thread thread) {
        try {
            thread.join();
        } catch (InterruptedException interrupted) {
            throw new IllegalStateException(interrupted);
        }
    }

    private static OperationOutput log(List<String> lines) {
        return new OperationOutput() {
            @Override
            public void line(String text) {
                lines.add(text);
            }

            @Override
            public void run(String runId) {
            }
        };
    }
}
