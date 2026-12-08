package org.ulpgc.tarantino.bench.network;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SshComputerTest {

    private static final String IMAGE = "querytarantino/tarantino-bench:3f2a9c1e";

    @Test
    void runsEachEndInABenchContainerWithHostNetworkingOverSsh() {
        SshComputer node = new SshComputer("n2", "10.0.0.12", "10.0.0.12", IMAGE, command -> "");

        assertEquals(List.of("ssh", "-n", "-o", "BatchMode=yes", "10.0.0.12",
                        "docker run --rm --network host " + IMAGE + " network-server 7099"),
                node.command("network-server", "7099"));
    }

    @Test
    void namesTheServerContainerSoItCanBeRemovedWhenTheServerHasToBeEnded() {
        SshComputer node = new SshComputer("n2", "10.0.0.12", "10.0.0.12", IMAGE, command -> "");

        assertEquals(List.of("ssh", "-n", "-o", "BatchMode=yes", "10.0.0.12",
                        "docker run --rm --name tarantino-network-server --network host " + IMAGE + " network-server 7099"),
                node.command(List.of("--name", SshComputer.SERVER_CONTAINER), "network-server", "7099"));
        assertEquals(List.of("ssh", "-n", "-o", "BatchMode=yes", "10.0.0.12", "docker rm -f tarantino-network-server"),
                node.removeServerCommand());
    }

    @Test
    void readsTheMeasureFromTheLastLineTheClientPrinted() {
        List<List<String>> ran = new ArrayList<>();
        SshComputer node = new SshComputer("n1", "10.0.0.11", "10.0.0.11", IMAGE, command -> {
            ran.add(command);
            return "Unable to find image locally\n212.0,655.5,111.13\n\n";
        });

        LinkMeasure link = node.measure("10.0.0.12", 7099);

        assertEquals(new LinkMeasure(212.0, 655.5, 111.13), link);
        assertEquals(List.of(node.command("network-client", "10.0.0.12", "7099")), ran);
    }
}
