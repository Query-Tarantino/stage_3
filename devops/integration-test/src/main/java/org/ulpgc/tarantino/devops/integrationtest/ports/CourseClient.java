package org.ulpgc.tarantino.devops.integrationtest.ports;

import java.nio.file.Path;
import java.util.Optional;
import java.util.function.Consumer;

/** The course's load client, {@code java -jar load-test.jar <public url>}, with the Java of the bench image (SPEC §9). */
public interface CourseClient {

    /** How long it runs before it is stopped: its ramp takes about 13 to 14 min. */
    int CLIENT_SECONDS = 900;

    /** Its exit code, 0 when it was stopped at its limit, since it never ends; every line it prints goes to {@code lines}. */
    int run(Path jar, String publicUrl, Consumer<String> lines);

    /** The image it runs with when this machine lacks it, as {@code all.sh} refused to start without it. */
    Optional<String> missingImage();
}
