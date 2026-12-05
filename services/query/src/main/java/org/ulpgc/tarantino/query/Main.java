package org.ulpgc.tarantino.query;

import org.ulpgc.tarantino.common.config.TarantinoConfig;
import org.ulpgc.tarantino.common.config.TarantinoService;
import org.ulpgc.tarantino.common.http.Dependency;
import org.ulpgc.tarantino.common.http.Health;
import org.ulpgc.tarantino.common.startup.Connections;
import org.ulpgc.tarantino.common.startup.Startup;
import org.ulpgc.tarantino.query.commands.QueryRole;

import java.util.List;

/** Standalone development entry point for {@code query} until {@code worker} wires {@link QueryRole} (SPEC §2.2). */
public class Main {

    public static void main(String[] args) {
        TarantinoConfig config = TarantinoConfig.fromEnvironment(TarantinoService.QUERY);
        Connections connections = Connections.open(config);
        QueryRole role = QueryFactory.role(config, connections);
        Dependency snapshot = new Dependency(Health.SNAPSHOT, () -> role.readiness().ready());
        Startup.start(config, connections, List.of(snapshot), QueryFactory.routes(config, role));
        role.start();
        Runtime.getRuntime().addShutdownHook(new Thread(role::stop));
    }
}
