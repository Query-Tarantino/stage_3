package org.ulpgc.tarantino.frontend.adapters.http;

import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;
import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.util.Map;
import java.util.Set;

/**
 * Keeps the admin API to the browser of this computer: it listens on {@code 127.0.0.1}, refuses a {@code Host} that
 * is not its own, which a page of another site could only send by DNS rebinding, and refuses a change sent from
 * another origin (SPEC §14.4).
 */
public final class LocalOnly {

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");
    private static final String POLICY = "default-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'";

    private static final String PROBLEM = "application/problem+json";

    private final String authority;
    private final String localhost;

    public LocalOnly(int port) {
        this.authority = "127.0.0.1:" + port;
        this.localhost = "localhost:" + port;
    }

    public void register(Javalin app) {
        app.before(this::check);
    }

    private void check(Context context) {
        context.header("Content-Security-Policy", POLICY);
        context.header("X-Content-Type-Options", "nosniff");
        context.header("Cache-Control", "no-store");
        String host = context.header("Host");
        if (!authority.equals(host) && !localhost.equals(host)) {
            forbid(context, "Unknown host " + host);
            return;
        }
        String origin = context.header("Origin");
        if (!SAFE_METHODS.contains(context.method().name()) && origin != null && !origin.endsWith("//" + host)) {
            forbid(context, "Changes come only from this page");
        }
    }

    private static void forbid(Context context, String detail) {
        context.status(HttpStatus.FORBIDDEN).contentType(PROBLEM)
                .result(TarantinoJson.write(Map.of("type", "about:blank", "title", "Forbidden", "status", HttpStatus.FORBIDDEN.getCode(), "detail", detail)));
        context.skipRemainingHandlers();
    }
}
