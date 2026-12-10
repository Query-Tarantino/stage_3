package org.ulpgc.tarantino.frontend.adapters;

import org.ulpgc.tarantino.devops.core.ports.ProcessRunner;

import java.awt.Desktop;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;

/** Opens the web interface in the default browser, with the system's own opener when AWT has none (SPEC §14.1). */
public final class BrowserOpener {

    private static final Duration TIMEOUT = Duration.ofSeconds(20);

    private final ProcessRunner processes;

    public BrowserOpener(ProcessRunner processes) {
        this.processes = processes;
    }

    public boolean open(URI page) {
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(page);
                return true;
            }
        } catch (IOException | UnsupportedOperationException noBrowser) {
            return openWithSystem(page);
        }
        return openWithSystem(page);
    }

    private boolean openWithSystem(URI page) {
        String system = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        List<String> command = system.contains("win") ? List.of("rundll32", "url.dll,FileProtocolHandler", page.toString())
                : system.contains("mac") ? List.of("open", page.toString()) : List.of("xdg-open", page.toString());
        try {
            return processes.run(command, Path.of(System.getProperty("user.home")), TIMEOUT, line -> { }) == 0;
        } catch (RuntimeException noOpener) {
            return false;
        }
    }
}
