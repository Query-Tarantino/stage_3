package org.ulpgc.tarantino.bench.manifest;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.bench.network.SessionInventory;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class NodeFactsManifestTest {

    private static final String FACTS = """
            {"cpu": "Intel(R) Core(TM) i5-12500", "cores": 12, "memory_bytes": 17179869184, "disk_bytes": 500, "free_disk_bytes": 300,
             "operating_system": "Windows 11 10.0 amd64", "docker_info": {"ServerVersion": "27.3.1", "OperatingSystem": "Docker Desktop",
             "NCPU": 12, "MemTotal": 8000, "SecurityOptions": ["name=seccomp"]},
             "containers": [{"Name": "/node-worker-1", "Config": {"Labels": {"com.docker.compose.service": "worker"},
               "Env": ["JAVA_VERSION=25", "JAVA_TOOL_OPTIONS=-Xmx2g", "TARANTINO_ROLES=query"]}}],
             "interface": "Ethernet", "link_speed_mbps": null}
            """;

    @Test
    void readsANodeFromWhatDeploymentNodeFactsPrinted() {
        NodeManifest node = NodeManifest.ofFacts(new SessionInventory.Node("n2", "10.0.0.2", "10.0.0.2"), DockerState.tree(FACTS), List.of(), null);

        assertEquals(new HostInfo("Intel(R) Core(TM) i5-12500", 12, 17_179_869_184L, 500, 300, "Windows 11 10.0 amd64"), node.host());
        assertEquals(new DockerState("27.3.1", "Docker Desktop", 12, 8000, false), node.docker());
        assertEquals(Map.of("TARANTINO_ROLES", "query"), node.processes().get("worker").tarantinoVariables());
        assertNull(node.linkSpeedMbps());
    }

    @Test
    void findsTheSessionInTheDesktopServicesHomeAndElseWhereSessionShWroteIt() {
        assertEquals(Path.of("/data/tarantino-home", "session.env"), Lab.sessionEnv(Map.of("TARANTINO_HOME", "/data/tarantino-home")));
        assertEquals(Path.of(System.getProperty("user.home"), "tarantino", "session.env"), Lab.sessionEnv(Map.of()));
    }
}
