package org.ulpgc.tarantino.devops.integrationtest.adapters;

import org.junit.jupiter.api.Test;
import org.ulpgc.tarantino.bench.network.Computer;
import org.ulpgc.tarantino.bench.network.LinkMeasure;
import org.ulpgc.tarantino.devops.integrationtest.commands.ScriptedGroup;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GroupLabNodesTest {

    private final List<String> steps = new CopyOnWriteArrayList<>();
    private final ScriptedGroup group = new ScriptedGroup(steps, 0);

    @Test
    void readsANodesFactsFromItsNodeFactsLine() {
        group.printed.put("deployment.node-facts n2", List.of("Reading this computer", "{\"cores\": 8}"));

        assertEquals("{\"cores\": 8}", new GroupLabNodes(group).facts("n2"));
        assertThrows(IllegalStateException.class, () -> new GroupLabNodes(group).facts("n3"));
    }

    @Test
    void measuresALinkWithTheNodesOwnClientAndServesWithItsOwnServer() throws IOException {
        group.printed.put("integration-test.network-client n1", List.of("150.0,410.5,112.3"));
        Computer n1 = new GroupLabNodes(group).endpoint("n1", "10.0.0.1");

        assertEquals(new LinkMeasure(150.0, 410.5, 112.3), n1.measure("10.0.0.2", 7099));
        try (Computer.ServerRun server = n1.serve(7099)) {
            server.awaitEnd();
            assertEquals(7099, server.port());
        }
        assertEquals(List.of("integration-test.network-client n1 10.0.0.2 7099", "start integration-test.network-server n1 7099",
                "stop integration-test.network-server n1"), steps);
    }

    @Test
    void asksAProcessOfANodeThroughNodeGetAndGivesBackWhatCurlPrinted() throws IOException {
        group.printed.put("monitor.node-get n2", List.of("HTTP/1.1 200 OK\r", "Content-Type: application/json\r", "\r", "{\"ready\": true}"));

        assertEquals("HTTP/1.1 200 OK\nContent-Type: application/json\n\n{\"ready\": true}",
                new GroupLabNodes(group).getInside("n2", "worker", "http://localhost:7000/ready/query"));
        assertEquals("monitor.node-get n2 worker http://localhost:7000/ready/query", steps.getLast());
        group.failing.add("monitor.node-get n3");
        assertThrows(IOException.class, () -> new GroupLabNodes(group).getInside("n3", "worker", "http://localhost:7000/health"));
    }
}
