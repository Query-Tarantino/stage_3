package org.ulpgc.tarantino.bench.freshness;

import java.net.URI;

/** A worker asked at its own address, not through a gateway (SPEC §9). */
public record Backend(String workerId, String node, URI address) {
}
