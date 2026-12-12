package org.ulpgc.tarantino.devops.deployment.model.group;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where a group's registry answers: the peer API of the computer that created it. Its join code is
 * {@code <address>:<peer port>/<group_id>}, and the address alone also works (SPEC §14.3).
 */
public record RegistryAddress(String host, int port) {

    private static final Pattern CODE = Pattern.compile("^([0-9]{1,3}(?:\\.[0-9]{1,3}){3})(?::([0-9]{1,5}))?(?:/([0-9a-f-]{36}))?$");
    private static final int HIGHEST_PORT = 65535;

    public RegistryAddress {
        if (port < 1 || port > HIGHEST_PORT) {
            throw new IllegalArgumentException("Not a port: " + port);
        }
    }

    public static Join parse(String code, int defaultPort) {
        Matcher matcher = CODE.matcher(code == null ? "" : code.strip());
        if (!matcher.matches()) {
            throw new IllegalArgumentException("A join code is <IPv4 address>[:<port>][/<group_id>]: " + code);
        }
        int port = matcher.group(2) == null ? defaultPort : Integer.parseInt(matcher.group(2));
        return new Join(new RegistryAddress(matcher.group(1), port), matcher.group(3));
    }

    public String code(String groupId) {
        return host + ":" + port + "/" + groupId;
    }

    public String base() {
        return "http://" + host + ":" + port;
    }

    /** A parsed join code; {@code groupId} is null when only the address was given. */
    public record Join(RegistryAddress registry, String groupId) {
    }
}
