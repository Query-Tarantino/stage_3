package org.ulpgc.tarantino.devops.core.adapters;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SystemProcessRunnerTest {

    private static final String JAVA = ProcessHandle.current().info().command().orElse("java");

    @TempDir
    Path directory;

    @Test
    void passesEachArgumentAsItIsAndKeepsTheExitCodeAndTheOutput() throws Exception {
        Path program = program("Echo", "System.out.println(String.join(\"|\", args)); System.exit(3);");
        List<String> lines = new ArrayList<>();

        int code = new SystemProcessRunner().run(List.of(JAVA, program.toString(), "two words", "$HOME", "a;b"),
                directory, Duration.ofMinutes(1), lines::add);

        assertEquals(3, code);
        assertEquals(List.of("two words|$HOME|a;b"), lines);
    }

    @Test
    void stopsAProcessThatOutlivesItsTimeout() throws Exception {
        Path program = program("Sleep", "Thread.sleep(60_000);");
        List<String> lines = new ArrayList<>();

        int code = new SystemProcessRunner().run(List.of(JAVA, program.toString()), directory, Duration.ofSeconds(5), lines::add);

        assertEquals(SystemProcessRunner.TIMED_OUT, code);
        assertTrue(lines.getLast().startsWith("Timed out after 5 s"));
    }

    private Path program(String name, String body) throws Exception {
        Path file = directory.resolve(name + ".java");
        Files.writeString(file, "class " + name + " { public static void main(String[] args) throws Exception { " + body + " } }");
        return file;
    }
}
