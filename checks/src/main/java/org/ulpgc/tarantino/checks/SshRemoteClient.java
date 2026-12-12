package org.ulpgc.tarantino.checks;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Runs commands on remote cluster nodes over non-interactive SSH ({@code ssh -n -o BatchMode=yes}), following the
 * session inventory and SSH pattern of {@code bench network} (SPEC §2.4 and §4.7).
 */
final class SshRemoteClient {

    static final int SSH_TRANSPORT_ERROR_EXIT_CODE = 255;

    private final RemoteExecutor executor;
    private final Optional<String> sshUser;
    private final Duration connectTimeout;
    private final Duration commandTimeout;

    SshRemoteClient(RemoteExecutor executor, Optional<String> sshUser, Duration connectTimeout, Duration commandTimeout) {
        this.executor = executor;
        this.sshUser = sshUser == null ? Optional.empty() : sshUser;
        this.connectTimeout = requirePositive(connectTimeout, "connectTimeout");
        this.commandTimeout = requirePositive(commandTimeout, "commandTimeout");
    }

    RemoteExecutor.CommandResult run(NodeInventory.Node node, List<String> remoteArguments)
            throws IOException, InterruptedException {
        if (remoteArguments == null || remoteArguments.isEmpty()) {
            throw new IllegalArgumentException("remoteArguments must not be empty");
        }
        List<String> sshCommand = buildSshCommand(node, remoteArguments);
        RemoteExecutor.CommandResult result = executor.execute(sshCommand, commandTimeout);
        if (result.exitCode() == SSH_TRANSPORT_ERROR_EXIT_CODE) {
            String details = result.stderr().isBlank() ? "connection closed or refused" : result.stderr().strip();
            throw new IOException("SSH connection failed for node " + node.name() + " (" + node.address() + "): " + details);
        }
        return result;
    }

    List<String> buildSshCommand(NodeInventory.Node node, List<String> remoteArguments) {
        String destination = sshUser.map(user -> user + "@" + node.address()).orElse(node.address());
        long connectSeconds = Math.max(1L, connectTimeout.toSeconds());
        String remoteCommand = remoteArguments.stream()
                .map(SshRemoteClient::shellQuote)
                .collect(Collectors.joining(" "));
        return List.of(
                "ssh",
                "-n",
                "-o", "BatchMode=yes",
                "-o", "ConnectTimeout=" + connectSeconds,
                "--",
                destination,
                remoteCommand
        );
    }

    static String shellQuote(String argument) {
        if (argument == null) {
            throw new IllegalArgumentException("Remote argument must not be null");
        }
        if (argument.indexOf('\0') >= 0 || argument.indexOf('\r') >= 0 || argument.indexOf('\n') >= 0) {
            throw new IllegalArgumentException("Remote argument contains forbidden control characters");
        }
        return "'" + argument.replace("'", "'\"'\"'") + "'";
    }

    private static Duration requirePositive(Duration duration, String name) {
        if (duration == null || duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return duration;
    }
}
