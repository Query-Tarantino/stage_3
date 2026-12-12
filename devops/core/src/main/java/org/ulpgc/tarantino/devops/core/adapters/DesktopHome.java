package org.ulpgc.tarantino.devops.core.adapters;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;

/** Where the desktop service keeps its state, {@code TARANTINO_HOME} or the default of each system (SPEC §4.7). */
public final class DesktopHome {

    static final String VARIABLE = "TARANTINO_HOME";
    private static final String APPLICATION = "QueryTarantino";
    private static final String LINUX_APPLICATION = "query-tarantino";

    private DesktopHome() {
    }

    public static Path resolve(Map<String, String> environment, String operatingSystem, Path userHome) {
        String configured = environment.get(VARIABLE);
        if (configured != null && !configured.isBlank()) {
            return Path.of(configured);
        }
        String system = operatingSystem.toLowerCase(Locale.ROOT);
        if (system.contains("win")) {
            String localAppData = environment.getOrDefault("LOCALAPPDATA", userHome.resolve("AppData").resolve("Local").toString());
            return Path.of(localAppData, APPLICATION);
        }
        if (system.contains("mac")) {
            return userHome.resolve("Library").resolve("Application Support").resolve(APPLICATION);
        }
        String dataHome = environment.get("XDG_DATA_HOME");
        Path base = dataHome == null || dataHome.isBlank() ? userHome.resolve(".local").resolve("share") : Path.of(dataHome);
        return base.resolve(LINUX_APPLICATION);
    }

    public static Path current() {
        return resolve(System.getenv(), System.getProperty("os.name"), Path.of(System.getProperty("user.home")));
    }
}
