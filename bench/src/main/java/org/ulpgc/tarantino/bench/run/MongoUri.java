package org.ulpgc.tarantino.bench.run;

import org.ulpgc.tarantino.common.config.TarantinoConfig;

import java.util.Map;
import java.util.Optional;

/**
 * The MongoDB a tool of {@code bench} reads: {@code TARANTINO_MONGO_URI}, or its default when it is unset or blank
 * (SPEC §4.7). A tool that needs only the database reads only this variable: {@code cluster/bench.sh} hands it the
 * deployment's variables too, and {@code TARANTINO_CANDIDATES=mirror} without the nodes' {@code TARANTINO_MIRROR} is
 * no configuration of a process.
 */
public final class MongoUri {

    private MongoUri() {
    }

    public static String of(Map<String, String> environment) {
        return Optional.ofNullable(environment.get(TarantinoConfig.MONGO_URI))
                .map(String::strip)
                .filter(uri -> !uri.isEmpty())
                .orElse(TarantinoConfig.DEFAULT_MONGO_URI);
    }
}
