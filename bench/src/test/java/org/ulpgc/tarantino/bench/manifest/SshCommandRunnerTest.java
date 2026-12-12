package org.ulpgc.tarantino.bench.manifest;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SshCommandRunnerTest {

    @Test
    void runsTheCommandOnTheNodeWithEachArgumentQuotedForTheRemoteShell() {
        List<List<String>> ran = new ArrayList<>();
        CommandRunner node = new SshCommandRunner("10.0.0.12", command -> {
            ran.add(command);
            return "28.3.2\n";
        });

        String version = node.output(List.of("docker", "info", "--format", "{{json .}}", "it's"));

        assertEquals("28.3.2\n", version);
        assertEquals(List.of(List.of("ssh", "-n", "-o", "BatchMode=yes", "10.0.0.12",
                "'docker' 'info' '--format' '{{json .}}' 'it'\\''s'")), ran);
    }
}
