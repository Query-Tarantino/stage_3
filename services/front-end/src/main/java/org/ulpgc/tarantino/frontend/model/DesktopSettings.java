package org.ulpgc.tarantino.frontend.model;

import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

/** The desktop service's variables (SPEC §4.7), read once at startup. */
public record DesktopSettings(Path home, int desktopPort, int peerPort, int discoveryPort, Optional<String> lanAddress) {

    static final String DESKTOP_PORT = "TARANTINO_DESKTOP_PORT";
    static final String PEER_PORT = "TARANTINO_PEER_PORT";
    static final String DISCOVERY_PORT = "TARANTINO_DISCOVERY_PORT";
    static final String LAN_ADDRESS = "TARANTINO_LAN_ADDRESS";
    private static final int DEFAULT_DESKTOP_PORT = 7070;
    private static final int DEFAULT_PEER_PORT = 7071;
    private static final int DEFAULT_DISCOVERY_PORT = 7072;
    private static final int HIGHEST_PORT = 65535;

    public static DesktopSettings read(Path home, Map<String, String> environment) {
        String address = environment.get(LAN_ADDRESS);
        return new DesktopSettings(home,
                port(environment, DESKTOP_PORT, DEFAULT_DESKTOP_PORT),
                port(environment, PEER_PORT, DEFAULT_PEER_PORT),
                port(environment, DISCOVERY_PORT, DEFAULT_DISCOVERY_PORT),
                address == null || address.isBlank() ? Optional.empty() : Optional.of(address.strip()));
    }

    private static int port(Map<String, String> environment, String variable, int fallback) {
        String value = environment.get(variable);
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            int port = Integer.parseInt(value.strip());
            if (port < 1 || port > HIGHEST_PORT) {
                throw new NumberFormatException();
            }
            return port;
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException(variable + " must be a port from 1 to " + HIGHEST_PORT + ": " + value);
        }
    }
}
