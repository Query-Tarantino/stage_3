package org.ulpgc.tarantino.devops.core.adapters;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DesktopHomeTest {

    private static final Path USER_HOME = Path.of("home", "ana");

    @Test
    void takesTheVariableWhenItIsSet() {
        assertEquals(Path.of("state"), DesktopHome.resolve(Map.of(DesktopHome.VARIABLE, "state"), "Linux", USER_HOME));
    }

    @Test
    void usesEachSystemsPlaceForApplicationData() {
        assertEquals(Path.of("C:", "Users", "ana", "AppData", "Local", "QueryTarantino"),
                DesktopHome.resolve(Map.of("LOCALAPPDATA", Path.of("C:", "Users", "ana", "AppData", "Local").toString()), "Windows 11", USER_HOME));
        assertEquals(USER_HOME.resolve("Library").resolve("Application Support").resolve("QueryTarantino"),
                DesktopHome.resolve(Map.of(), "Mac OS X", USER_HOME));
        assertEquals(USER_HOME.resolve(".local").resolve("share").resolve("query-tarantino"),
                DesktopHome.resolve(Map.of(), "Linux", USER_HOME));
        assertEquals(Path.of("data", "query-tarantino"), DesktopHome.resolve(Map.of("XDG_DATA_HOME", "data"), "Linux", USER_HOME));
    }
}
