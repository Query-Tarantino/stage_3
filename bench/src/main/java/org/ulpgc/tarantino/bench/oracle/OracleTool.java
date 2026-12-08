package org.ulpgc.tarantino.bench.oracle;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ulpgc.tarantino.bench.corpus.CorpusCache;
import org.ulpgc.tarantino.common.terms.FileStopwordsLoader;
import org.ulpgc.tarantino.common.terms.Tokenizer;

import java.nio.file.Path;
import java.util.List;

/**
 * {@code bench oracle <cache directory> <workload directory>}: computes the five files of {@code workload/expected/}
 * from the corpus cache, with the crawler's split, the tokenizer and stopwords of {@code common} and the ranking of
 * §7, and with neither design (SPEC §9).
 */
public final class OracleTool {

    static final int DONE = 0;
    static final int WRONG_USAGE = 2;
    static final String STOPWORDS = "stopwords.txt";
    static final String EXPECTED = "expected";

    private static final Logger LOGGER = LoggerFactory.getLogger(OracleTool.class);

    private OracleTool() {
    }

    public static int run(List<String> args) {
        if (args.size() != 2) {
            LOGGER.error("Usage: bench oracle <cache directory> <workload directory>");
            return WRONG_USAGE;
        }
        Path workload = Path.of(args.get(1));
        Tokenizer tokenizer = new Tokenizer(new FileStopwordsLoader(workload.resolve(STOPWORDS)).stopwords());
        OracleWorkload books = OracleWorkload.read(workload);
        ExpectedResults expected = new Oracle(tokenizer, new CacheBookBodies(new CorpusCache(Path.of(args.getFirst())))).compute(books);
        expected.writeTo(workload.resolve(EXPECTED));
        LOGGER.info("Wrote the expected results of {} books, {} queries and {} probes to {}", books.corpus().size(),
                books.queries().size(), expected.probes().size(), workload.resolve(EXPECTED));
        return DONE;
    }
}
