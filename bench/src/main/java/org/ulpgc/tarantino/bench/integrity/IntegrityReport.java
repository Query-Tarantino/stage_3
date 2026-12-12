package org.ulpgc.tarantino.bench.integrity;

import org.ulpgc.tarantino.common.json.TarantinoJson;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

/** The {@code integrity.json} of a run (SPEC §8.5), with {@code data_loss} true when any of its data-loss lists is not empty. */
public record IntegrityReport(Instant checkedAt, int generation, DocumentsReport documents, StatesReport states, IndexReport index,
                              boolean dataLoss) {

    public static final String FILE_NAME = "integrity.json";

    static IntegrityReport of(Instant checkedAt, int generation, DocumentsReport documents, StatesReport states, IndexReport index) {
        return new IntegrityReport(checkedAt, generation, documents, states, index, documents.hasDataLoss() || states.hasDataLoss());
    }

    public Path writeTo(Path runDirectory) {
        try {
            return Files.writeString(runDirectory.resolve(FILE_NAME),
                    TarantinoJson.mapper().writerWithDefaultPrettyPrinter().writeValueAsString(this));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
