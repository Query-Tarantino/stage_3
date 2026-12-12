package org.ulpgc.tarantino.bench.oracle;

import org.ulpgc.tarantino.bench.corpus.CorpusChecksums;
import org.ulpgc.tarantino.bench.load.SearchLoadGenerator;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What the oracle answers for (SPEC §9), from {@code workload/}: the books of {@code corpus.sha256}, those of each
 * tranche and of the CI sample, and the queries of {@code queries.txt}.
 */
public record OracleWorkload(List<Integer> corpus, Set<Integer> tranche1, Set<Integer> tranche2, Set<Integer> sample,
                             List<String> queries) {

    public static OracleWorkload read(Path workload) {
        try {
            return new OracleWorkload(CorpusChecksums.parse(Files.readString(workload.resolve("corpus.sha256"))).bookIds(),
                    bookIds(workload.resolve("tranche1_ids.txt")), bookIds(workload.resolve("tranche2_ids.txt")),
                    bookIds(workload.resolve("sample_ids.txt")), SearchLoadGenerator.loadQueries(workload.resolve("queries.txt")));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Set<Integer> bookIds(Path file) throws IOException {
        return Files.readAllLines(file).stream()
                .map(String::strip)
                .filter(line -> !line.isEmpty())
                .map(Integer::parseInt)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }
}
