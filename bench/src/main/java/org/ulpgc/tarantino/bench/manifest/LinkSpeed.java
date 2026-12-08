package org.ulpgc.tarantino.bench.manifest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * The link speed of a node's lab interface, in Mb/s (SPEC §9): what its kernel reports in
 * {@code /sys/class/net/<interface>/speed}, for the interface {@code TARANTINO_INTERFACE_<node>} names. {@code null}
 * when the inventory names none, or the interface reports no speed, as a virtual one does.
 */
final class LinkSpeed {

    static final String SPEED_FILE = "/sys/class/net/%s/speed";

    private static final Logger LOGGER = LoggerFactory.getLogger(LinkSpeed.class);

    private LinkSpeed() {
    }

    static Integer of(CommandRunner node, String interfaceName) {
        if (interfaceName == null) {
            return null;
        }
        try {
            int megabitsPerSecond = Integer.parseInt(node.output(List.of("cat", SPEED_FILE.formatted(interfaceName))).strip());
            return megabitsPerSecond > 0 ? megabitsPerSecond : null;
        } catch (RuntimeException e) {
            LOGGER.warn("Interface {} reported no link speed: {}", interfaceName, e.getMessage());
            return null;
        }
    }
}
