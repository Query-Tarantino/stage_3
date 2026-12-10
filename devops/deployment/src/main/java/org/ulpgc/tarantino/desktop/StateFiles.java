package org.ulpgc.tarantino.desktop;

import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.nio.file.*;

public final class StateFiles {
    private StateFiles() {}

    public static <T> T read(Path file, Class<T> type) throws IOException {
        return TarantinoJson.mapper().readValue(file.toFile(), type);
    }

    public static void save(Path file, Object value) throws IOException {
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), ".save-", ".json");
        try {
            TarantinoJson.mapper().writeValue(temporary.toFile(), value);
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
