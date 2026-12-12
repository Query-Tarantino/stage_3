package org.ulpgc.tarantino.frontend.adapters.http;

import io.javalin.Javalin;
import io.javalin.http.staticfiles.Location;
import io.javalin.json.JavalinJackson;
import org.ulpgc.tarantino.common.http.ProblemDetails;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.util.List;
import java.util.function.Consumer;

/** The web interface and the admin API on {@code 127.0.0.1:TARANTINO_DESKTOP_PORT} (SPEC §14.4 and §14.5). */
public final class WebServer {

    static final String LOOPBACK = "127.0.0.1";
    private static final String PAGES = "/web";

    private WebServer() {
    }

    public static Javalin start(int port, List<Consumer<Javalin>> routes) {
        Javalin app = Javalin.create(javalin -> {
            javalin.showJavalinBanner = false;
            javalin.jsonMapper(new JavalinJackson(TarantinoJson.mapper(), false));
            javalin.staticFiles.add(PAGES, Location.CLASSPATH);
        });
        new LocalOnly(port).register(app);
        ProblemDetails.register(app);
        routes.forEach(route -> route.accept(app));
        return app.start(LOOPBACK, port);
    }
}
