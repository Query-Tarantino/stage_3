package org.ulpgc.tarantino.common.http;

import io.javalin.Javalin;

import java.time.Clock;
import java.time.Instant;

/** {@code GET /internal/time} of every worker and {@code control} (SPEC §6.8): the process's clock, for {@code bench}'s offsets. */
public record ProcessTime(Instant now) {

    public static final String PATH = "/internal/time";

    public static void register(Javalin app, Clock clock) {
        app.get(PATH, context -> context.json(new ProcessTime(clock.instant())));
    }
}
