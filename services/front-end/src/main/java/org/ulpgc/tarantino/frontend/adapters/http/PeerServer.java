package org.ulpgc.tarantino.frontend.adapters.http;

import io.javalin.Javalin;
import io.javalin.json.JavalinJackson;
import org.ulpgc.tarantino.common.http.ProblemDetails;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/** The peer API on {@code TARANTINO_PEER_PORT} of the LAN address, for the other computers of the group (SPEC §14.4). */
public final class PeerServer {

    private static final String EVERY_ADDRESS = "0.0.0.0";

    private PeerServer() {
    }

    /** The started server, or empty when another program holds the port. */
    public static Optional<Javalin> start(int port, List<Consumer<Javalin>> routes) {
        Javalin app = Javalin.create(javalin -> {
            javalin.showJavalinBanner = false;
            javalin.jsonMapper(new JavalinJackson(TarantinoJson.mapper(), false));
        });
        ProblemDetails.register(app);
        app.get("/peer/health", context -> context.json(Map.of("status", "UP")));
        routes.forEach(route -> route.accept(app));
        try {
            return Optional.of(app.start(EVERY_ADDRESS, port));
        } catch (RuntimeException portTaken) {
            app.stop();
            return Optional.empty();
        }
    }
}
