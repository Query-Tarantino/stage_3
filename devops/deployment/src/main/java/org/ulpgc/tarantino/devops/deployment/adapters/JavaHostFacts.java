package org.ulpgc.tarantino.devops.deployment.adapters;

import com.sun.management.OperatingSystemMXBean;
import org.ulpgc.tarantino.devops.deployment.ports.HostFacts;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.net.Inet4Address;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Optional;
import java.util.regex.Pattern;

/** The memory, disk and LAN address of this computer, from the JVM and {@link NetworkInterface} (SPEC §14.1). */
public final class JavaHostFacts implements HostFacts {

    private static final Pattern VIRTUAL_ADAPTER = Pattern.compile("(?i)vethernet|virtual|docker|veth|^br-|virbr|vmnet|vbox|wsl|hyper-v");

    private final Path home;
    private final Optional<String> configuredAddress;

    public JavaHostFacts(Path home, Optional<String> configuredAddress) {
        this.home = home;
        this.configuredAddress = configuredAddress;
    }

    @Override
    public long totalMemoryBytes() {
        return ((OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean()).getTotalMemorySize();
    }

    @Override
    public long freeDiskBytes() {
        try {
            Files.createDirectories(home);
            return Files.getFileStore(home).getUsableSpace();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public Optional<String> lanAddress() {
        return configuredAddress.isPresent() ? configuredAddress : firstSiteLocalAddress();
    }

    static Optional<String> firstSiteLocalAddress() {
        try {
            return NetworkInterface.networkInterfaces()
                    .filter(JavaHostFacts::upAndNotLoopback)
                    .sorted(Comparator.comparing(JavaHostFacts::virtual))
                    .flatMap(NetworkInterface::inetAddresses)
                    .filter(address -> address instanceof Inet4Address && address.isSiteLocalAddress())
                    .map(address -> address.getHostAddress())
                    .findFirst();
        } catch (SocketException e) {
            return Optional.empty();
        }
    }

    private static boolean virtual(NetworkInterface networkInterface) {
        return VIRTUAL_ADAPTER.matcher(networkInterface.getDisplayName()).find();
    }

    private static boolean upAndNotLoopback(NetworkInterface networkInterface) {
        try {
            return networkInterface.isUp() && !networkInterface.isLoopback() && !networkInterface.isVirtual();
        } catch (SocketException e) {
            return false;
        }
    }
}
