package org.ulpgc.tarantino.bench.figures;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FiguresToolTest {

    private static final String RUN = "20261212-100000-local-comparison-3f2a9c1";

    @Test
    void passesWhenEveryFigureNamesARunAndAFileThatExist(@TempDir Path benchmarks) throws IOException {
        run(benchmarks);
        Files.writeString(benchmarks.resolve("runs").resolve(RUN).resolve("summary.csv"), "metric");
        Path figures = write(benchmarks, "Table 3,\"Indexing, both designs\"," + RUN + ",summary.csv,scripts/bench/local-comparison.sh",
                "Figure 2,The run as a whole," + RUN + ",,scripts/bench/local-comparison.sh");

        assertEquals(FiguresTool.DONE, FiguresTool.check(figures));
    }

    @Test
    void failsOnARunOrAFileThatIsNotThere(@TempDir Path benchmarks) throws IOException {
        run(benchmarks);
        Files.createDirectories(benchmarks.resolve("runs").resolve("not-a-run"));

        assertEquals(FiguresTool.FAILED, FiguresTool.check(write(benchmarks, "Table 3,Indexing,20261212-000000-gone-3f2a9c1,,")));
        assertEquals(FiguresTool.FAILED, FiguresTool.check(write(benchmarks, "Table 3,Indexing," + RUN + ",pairs.csv,")));
        assertEquals(FiguresTool.FAILED, FiguresTool.check(write(benchmarks, "Table 3,Indexing," + RUN)));
        assertEquals(FiguresTool.FAILED, FiguresTool.check(write(benchmarks, "Table 3,Indexing,not-a-run,,")));
        assertEquals(FiguresTool.FAILED, FiguresTool.check(write(benchmarks, "Table 3,Indexing,..,,")));
    }

    @Test
    void failsWithoutItsHeaderAndPassesWithoutRows(@TempDir Path benchmarks) throws IOException {
        Path figures = benchmarks.resolve("figures.csv");
        Files.writeString(figures, "item,run\n");
        assertEquals(FiguresTool.FAILED, FiguresTool.check(figures));

        assertEquals(FiguresTool.DONE, FiguresTool.check(write(benchmarks)));
        assertEquals(FiguresTool.FAILED, FiguresTool.check(benchmarks.resolve("missing.csv")));
    }

    @Test
    void readsQuotedFieldsWithCommasAndQuotes() {
        assertEquals(List.of("Table 1", "Search, p95 \"local\"", "run", "", "cmd"),
                FiguresTool.fields("Table 1,\"Search, p95 \"\"local\"\"\",run,,cmd"));
    }

    private static void run(Path benchmarks) throws IOException {
        Path run = Files.createDirectories(benchmarks.resolve("runs").resolve(RUN));
        Files.writeString(run.resolve("manifest.json"), "{}");
    }

    private static Path write(Path benchmarks, String... rows) throws IOException {
        Path figures = benchmarks.resolve("figures.csv");
        Files.write(figures, Stream.concat(Stream.of(FiguresTool.HEADER), Stream.of(rows)).toList());
        return figures;
    }
}
