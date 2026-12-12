package org.ulpgc.tarantino.devops.integrationtest.commands;

import org.ulpgc.tarantino.devops.deployment.model.deploy.DeploymentChoice;
import org.ulpgc.tarantino.devops.integrationtest.ports.BenchTools;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Experiment {@code index-freshness} (SPEC §9), as {@code scripts/bench/index-freshness.sh} ran it: design at
 * {@code W4} with tranche 1 published, then {@code bench freshness} times one book of tranche 2 at a time.
 */
public final class IndexFreshness implements GroupExperiment {

    public static final String NAME = "index-freshness";
    private static final int BOOKS = 30;
    private static final int MAX_BOOKS_WITH_TERM = 100;
    private static final int POLL_MILLIS = 10;
    private static final int GIVE_UP_SECONDS = 60;
    private static final String CONFIGURATION = "W4";
    private static final String CANDIDATES = "tranche1_ids.txt";
    private static final String TRANCHE_1 = "workload/" + CANDIDATES;
    private static final String TRANCHE_2 = "workload/tranche2_ids.txt";
    private static final String BOOK_TERMS = "workload/expected/book-terms.json";
    private static final String PUBLISH_TIMEOUT_SECONDS = "1800";
    private static final String WORKLOAD = "workload";

    private final BenchTools tools;
    private final Path root;

    public IndexFreshness(BenchTools tools, Path root) {
        this.tools = tools;
        this.root = root;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public DeploymentChoice choice(String design) {
        return new DeploymentChoice(design, CONFIGURATION, Map.of("TARANTINO_CANDIDATES", CANDIDATES));
    }

    @Override
    public List<String> plan(String design) {
        List<String> plan = new ArrayList<>(hypotheses(design));
        plan.add("Deploy: design " + design + " at " + CONFIGURATION + " with TARANTINO_CANDIDATES=" + CANDIDATES + ", and wait for tranche 1 to be published");
        plan.add("Books: the first " + BOOKS + " of " + TRANCHE_2 + " whose term in " + BOOK_TERMS + " is in at most " + MAX_BOOKS_WITH_TERM + " books, one at a time");
        plan.add("Each book: the eligible backends from GET /ready/query; POST /ingest through the gateway of n1; GET /index/status/{book_id} every "
                + POLL_MILLIS + " ms until PUBLISHED; GET /search?q=<term>&limit=100 at each eligible backend every " + POLL_MILLIS
                + " ms until the book is in the answer, or not_visible after " + GIVE_UP_SECONDS + " s");
        return plan;
    }

    @Override
    public boolean measure(ExperimentRun run) {
        run.log().line("Corpus: deployment.seat-up checked every node's mirror against " + WorkloadFiles.CORPUS_SHA + " when it deployed");
        String books = String.valueOf(WorkloadFiles.books(root.resolve(TRANCHE_1)));
        if (tools.bench(List.of("wait", "PUBLISHED", books, PUBLISH_TIMEOUT_SECONDS), run.environment(), run.log()) != 0) {
            run.fail(NAME, "tranche 1 was not published within " + PUBLISH_TIMEOUT_SECONDS + " s");
            return false;
        }
        String gateway = run.environment().getOrDefault("TARANTINO_OPERATIONAL_URL", "");
        return tools.bench(List.of("freshness", run.directory().toString(), gateway, root.resolve(WORKLOAD).toString()), run.environment(), run.log()) == 0;
    }

    private static List<String> hypotheses(String design) {
        List<String> hypotheses = new ArrayList<>(design.equals("local") ? List.of(
                "H1: index_freshness has a p50 of 100 to 400 ms and a p95 under 1 s: after BatchPublished every instance reads the batch's postings, about 6,000 one-posting documents for one book, and its metadata from MongoDB, which load_ms of its snapshot line shows, before its state changes. Stage 2 has no measure of this case, because its query never loaded postings",
                "H2: index_freshness_all has a p95 under 1.5 s, the slowest of the four instances to load") : List.of(
                "H1: index_freshness has a p50 of 20 to 60 ms and a p95 under 150 ms: the entries are in the grid before the batch is published, so an instance only reads the batch document and the book's metadata entry, and load_ms is 0. Stage 2's query, which also read only batch ids on a refresh, showed a batch 37 ms after its publication at p50 and 54 ms at p95, on one host, plus here the 10 ms of the polling",
                "H2: index_freshness_all has a p95 under 200 ms"));
        hypotheses.add("H3: freshness_failures is 0; a lost BatchPublished would add at most TARANTINO_SNAPSHOT_SECONDS, 2 s, to that book");
        return hypotheses;
    }
}
