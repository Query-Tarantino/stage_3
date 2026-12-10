package org.ulpgc.tarantino.devops.deployment.model;

/**
 * One prerequisite of a computer and whether it is met, with the value found: a version, an address or a size in bytes.
 * The web interface turns its name into the text and the action it shows (SPEC §14.1).
 */
public record Prerequisite(String name, boolean met, String value) {

    public static final String DOCKER_CLIENT = "docker-client";
    public static final String DOCKER_DAEMON = "docker-daemon";
    public static final String COMPOSE = "compose";
    public static final String PEER_PORT = "peer-port";
    public static final String MEMORY = "memory";
    public static final String DISK = "disk";
    public static final String LAN_ADDRESS = "lan-address";
}
