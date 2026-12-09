package org.ulpgc.tarantino.checks;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SshAndInsideComposeTest {

    @Test
    void parsesNodeInventoryAndRejectsUnsafeEntries() {
        NodeInventory inventory = NodeInventory.parse(List.of(
                "# Lab session inventory",
                "TARANTINO_NODES=\"n1 n2 n3\"",
                "TARANTINO_ADDRESS_n1=10.0.0.11",
                "TARANTINO_ADDRESS_n2='10.0.0.12'",
                "TARANTINO_ADDRESS_n3=10.0.0.13",
                "TARANTINO_SSH_USER=tarantino"
        ));
        assertEquals(3, inventory.nodes().size());
        assertEquals("10.0.0.12", inventory.require("n2").address());
        assertEquals("tarantino", inventory.sshUser().orElseThrow());

        assertThrows(IllegalArgumentException.class, () -> NodeInventory.parse(List.of(
                "TARANTINO_NODES=n1 n2",
                "TARANTINO_ADDRESS_n1=10.0.0.11"
        )));
        assertThrows(IllegalArgumentException.class, () -> NodeInventory.parse(List.of(
                "TARANTINO_NODES=-oProxyCommand=evil",
                "TARANTINO_ADDRESS_-oProxyCommand=evil=10.0.0.11"
        )));
        assertThrows(IllegalArgumentException.class, () -> NodeInventory.parse(List.of(
                "TARANTINO_NODES=n1",
                "TARANTINO_ADDRESS_n1=10.0.0.11;rm -rf /"
        )));
    }

    @Test
    void buildsSafeSshCommandWithPosixQuotingAndDistinguishesTransportErrors() throws Exception {
        List<List<String>> captured = new ArrayList<>();
        RemoteExecutor recording = (command, timeout) -> {
            captured.add(command);
            return new RemoteExecutor.CommandResult(0, "ok", "");
        };
        SshRemoteClient ssh = new SshRemoteClient(
                recording, Optional.of("lab"), Duration.ofSeconds(4), Duration.ofSeconds(15));
        NodeInventory.Node node = new NodeInventory.Node("n2", "10.0.0.12");

        RemoteExecutor.CommandResult result = ssh.run(node, List.of("echo", "hello 'world' $(id)"));
        assertEquals(0, result.exitCode());
        assertEquals(1, captured.size());
        List<String> cmd = captured.getFirst();
        assertEquals("ssh", cmd.get(0));
        assertEquals("-n", cmd.get(1));
        assertEquals("-o", cmd.get(2));
        assertEquals("BatchMode=yes", cmd.get(3));
        assertEquals("-o", cmd.get(4));
        assertEquals("ConnectTimeout=4", cmd.get(5));
        assertEquals("--", cmd.get(6));
        assertEquals("lab@10.0.0.12", cmd.get(7));
        assertEquals("'echo' 'hello '\"'\"'world'\"'\"' $(id)'", cmd.get(8));

        assertThrows(IllegalArgumentException.class, () -> ssh.run(node, List.of("echo", "line1\nline2")));

        SshRemoteClient disconnecting = new SshRemoteClient(
                (command, timeout) -> new RemoteExecutor.CommandResult(255, "", "ssh: connect to host 10.0.0.12 port 22: Connection refused"),
                Optional.empty(), Duration.ofSeconds(4), Duration.ofSeconds(10));
        IOException disconnectError = assertThrows(IOException.class, () -> disconnecting.run(node, List.of("true")));
        assertTrue(disconnectError.getMessage().contains("SSH connection failed"));
        assertTrue(disconnectError.getMessage().contains("n2"));
    }

    @Test
    void insideComposeExecutesRemotelyViaSshWithoutLocalDocker() throws Exception {
        OpenApiValidator validator = OpenApiValidator.load(RepositoryFiles.require("api/openapi.yaml"));
        CheckedClient client = new CheckedClient(validator, Duration.ofSeconds(3), Duration.ofSeconds(12));
        List<List<String>> commands = new ArrayList<>();
        String httpResponse = "HTTP/1.1 100 Continue\r\n\r\n"
                + "HTTP/1.1 200 OK\r\n"
                + "Content-Type: application/json\r\n"
                + "\r\n"
                + "{\"status\":\"UP\"}";

        RemoteExecutor fakeSsh = (command, timeout) -> {
            commands.add(command);
            return new RemoteExecutor.CommandResult(0, httpResponse, "");
        };
        SshRemoteClient ssh = new SshRemoteClient(fakeSsh, Optional.empty(), Duration.ofSeconds(3), Duration.ofSeconds(15));
        InsideCompose insideCompose = new InsideCompose(client, ssh, Optional.of("cluster/compose.node.yml"), Duration.ofSeconds(12));
        NodeInventory.Node node = new NodeInventory.Node("n1", "10.0.0.11");

        CheckedClient.Response response = insideCompose.get(node, "worker", "http://localhost:7000/health", "/health");
        assertEquals(200, response.status());
        assertEquals("UP", response.json().get("status").asText());

        assertEquals(1, commands.size());
        assertEquals("ssh", commands.getFirst().getFirst());
        assertFalse(commands.getFirst().getFirst().equals("docker"));
        String remoteArg = commands.getFirst().getLast();
        assertTrue(remoteArg.contains("'docker' 'compose' '-f' 'cluster/compose.node.yml' 'exec' '-T' 'worker' 'curl' '-isS' '--max-time' '12' 'http://localhost:7000/health'"));
    }

    @Test
    void insideComposePropagatesRemoteFailureAndTimeoutAndRejectsUnsafeInputs() throws Exception {
        OpenApiValidator validator = OpenApiValidator.load(RepositoryFiles.require("api/openapi.yaml"));
        CheckedClient client = new CheckedClient(validator);
        NodeInventory.Node node = new NodeInventory.Node("n3", "10.0.0.13");

        InsideCompose remoteFailure = new InsideCompose(
                client,
                new SshRemoteClient((cmd, timeout) -> new RemoteExecutor.CommandResult(7, "", "curl: (7) Failed to connect"),
                        Optional.empty(), Duration.ofSeconds(2), Duration.ofSeconds(5)));
        IOException exitError = assertThrows(IOException.class,
                () -> remoteFailure.getRaw(node, "worker", "http://localhost:7000/health"));
        assertTrue(exitError.getMessage().contains("exit code 7"));
        assertTrue(exitError.getMessage().contains("n3"));

        InsideCompose remoteTimeout = new InsideCompose(
                client,
                new SshRemoteClient((cmd, timeout) -> {
                    throw new IOException("Remote command timed out after 5s");
                }, Optional.empty(), Duration.ofSeconds(2), Duration.ofSeconds(5)));
        IOException timeoutError = assertThrows(IOException.class,
                () -> remoteTimeout.getRaw(node, "worker", "http://localhost:7000/ready/query"));
        assertTrue(timeoutError.getMessage().contains("timed out"));

        assertThrows(IllegalArgumentException.class,
                () -> remoteFailure.remoteComposeArgs("worker;id", "http://localhost:7000/health"));
        assertThrows(IllegalArgumentException.class,
                () -> remoteFailure.remoteComposeArgs("worker", "file:///etc/passwd"));
    }

    @Test
    void processRemoteExecutorEnforcesTimeoutOnHangingSubprocess() {
        ProcessRemoteExecutor executor = new ProcessRemoteExecutor();
        boolean windows = System.getProperty("os.name").toLowerCase().contains("win");
        List<String> sleepCommand = windows
                ? List.of("powershell", "-NoProfile", "-Command", "Start-Sleep -Seconds 5")
                : List.of("sleep", "5");
        IOException error = assertThrows(IOException.class,
                () -> executor.execute(sleepCommand, Duration.ofMillis(200)));
        assertTrue(error.getMessage().contains("timed out"));
    }
}
