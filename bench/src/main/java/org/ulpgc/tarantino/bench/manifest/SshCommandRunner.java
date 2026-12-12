package org.ulpgc.tarantino.bench.manifest;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Runs each command on a node of the session over SSH (SPEC §2.4), with {@code -n} so a loop's input is not swallowed
 * and in batch mode so a missing key fails instead of asking. Each argument reaches the remote shell quoted, as given.
 */
public record SshCommandRunner(String address, CommandRunner local) implements CommandRunner {

    private static final String QUOTE = "'";
    private static final String ESCAPED_QUOTE = "'\\''";

    @Override
    public String output(List<String> command) {
        return local.output(command(address, command.stream().map(SshCommandRunner::quoted).collect(Collectors.joining(" "))));
    }

    /** {@code ssh -n -o BatchMode=yes <address> <remote command>}. */
    public static List<String> command(String address, String remoteCommand) {
        return List.of("ssh", "-n", "-o", "BatchMode=yes", address, remoteCommand);
    }

    private static String quoted(String argument) {
        return QUOTE + argument.replace(QUOTE, ESCAPED_QUOTE) + QUOTE;
    }
}
