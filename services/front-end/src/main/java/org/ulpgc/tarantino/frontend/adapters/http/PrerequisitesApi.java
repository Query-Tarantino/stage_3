package org.ulpgc.tarantino.frontend.adapters.http;

import io.javalin.Javalin;
import org.ulpgc.tarantino.devops.deployment.commands.CheckPrerequisites;

import java.util.Map;
import java.util.function.BooleanSupplier;

/** {@code GET /api/prerequisites}: what the page shows before {@code Configurar este equipo} (SPEC §14.1). */
public final class PrerequisitesApi {

    private final CheckPrerequisites prerequisites;
    private final BooleanSupplier peerListening;

    public PrerequisitesApi(CheckPrerequisites prerequisites, BooleanSupplier peerListening) {
        this.prerequisites = prerequisites;
        this.peerListening = peerListening;
    }

    public void register(Javalin app) {
        app.get("/api/prerequisites", context -> context.json(Map.of("prerequisites", prerequisites.check(peerListening.getAsBoolean()))));
    }
}
