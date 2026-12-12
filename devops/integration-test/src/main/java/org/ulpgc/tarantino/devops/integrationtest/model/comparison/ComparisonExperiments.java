package org.ulpgc.tarantino.devops.integrationtest.model.comparison;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The experiments of block {@code comparison} that deploy the group (SPEC §9), with the hypotheses and trials of
 * {@code scripts/bench/design-comparison.sh}, {@code grid-backups.sh}, {@code doc-replicas.sh} and {@code index-batch.sh}.
 */
public final class ComparisonExperiments {

    public static final String DESIGN_COMPARISON = "design-comparison";
    public static final String GRID_BACKUPS = "grid-backups";
    public static final String DOC_REPLICAS = "doc-replicas";
    public static final String INDEX_BATCH = "index-batch";
    public static final List<String> NAMES = List.of(DESIGN_COMPARISON, GRID_BACKUPS, DOC_REPLICAS, INDEX_BATCH);
    public static final List<String> DESIGNS = List.of("local", "grid");
    public static final List<String> CONFIGURATIONS = List.of("W1", "W2", "W3", "W4", "W2P4");
    public static final List<String> DEFAULT_CONFIGURATIONS = List.of("W1", "W2", "W3", "W4");
    private static final String PROCESS_SCALING = "W2P4";
    private static final String W4 = "W4";

    private ComparisonExperiments() {
    }

    /** The experiment of that name, design-comparison with these designs and configurations; empty for another name. */
    public static Optional<ComparisonExperiment> named(String name, List<String> designs, List<String> configurations) {
        return switch (name) {
            case DESIGN_COMPARISON -> Optional.of(designComparison(designs, configurations));
            case GRID_BACKUPS -> Optional.of(gridBackups());
            case DOC_REPLICAS -> Optional.of(docReplicas());
            case INDEX_BATCH -> Optional.of(indexBatch());
            default -> Optional.empty();
        };
    }

    public static ComparisonExperiment designComparison(List<String> designs, List<String> configurations) {
        requireOneOf("design", DESIGNS, designs);
        requireOneOf("configuration", CONFIGURATIONS, configurations);
        List<Trial> trials = configurations.stream().flatMap(configuration -> designs.stream()
                .map(design -> new Trial("design-" + design + "-config-" + configuration, design, configuration, true, Map.of()))).toList();
        List<String> hypotheses = new ArrayList<>(List.of(
                "Corpus: 2,800 books with 17,024,046 postings over 755,875 terms; batches of 250 write 1,850,575 entries, one per term and batch",
                "Stage 2: one indexer published 28.5 books/s with batches of 100 and 33.3 with 250, on one host, and spent its time writing postings to MongoDB (2.81 s per batch of 100 in JMH)",
                "Assumption: ingest_throughput exceeds index_throughput in every configuration, A's hypothesis; where it does not, index_throughput is the ingestion rate and Indexing H2 to H5 are inconclusive. H1 and H4 assume a lab network of at least 1 Gb/s, which the lab-network run of the first session checks before any trial",
                "Indexing H1: W1 local indexes 20 to 30 books/s, 120,000 to 180,000 postings/s: Stage 2's 33.3, minus postings writes that now wait for a majority of three mongod over the lab network",
                "Indexing H2: W1 grid indexes at least twice the books/s of W1 local in pairs.csv, which with H1 is 40 to 90, and we expect 50 to 80: its postings go to the maps of the worker's own member and MongoDB only gets the batch document, so reading and tokenizing set its pace",
                "Indexing H3: local scales from W1 by x1.6 to 1.8 at W2, x1.9 to 2.2 at W3 and x2.0 to 2.5 at W4, as Stage 2's x1.70 and x2.10 with 2 and 3 indexers: every indexer still writes its postings to the one primary on n1",
                "Indexing H4: grid scales from W1 by x1.7 to 1.9 at W2, x2.3 to 2.7 at W3 and x2.8 to 3.4 at W4: each putAll sends (N-1)/N of its entries to other nodes and waits for one synchronous backup, so it stays under linear, but above local in every configuration"));
        if (configurations.contains(PROCESS_SCALING)) {
            hypotheses.add("Indexing H5: W2P4 is process scaling, the instances of W4 on the two computers of W2. Against W2, local and grid both gain 20 to 45 %, as H3 and H4 at their midpoints give with the figures against W4; against W4, local is within 10 % and grid 15 to 30 % lower, sharing the CPUs and the network of two nodes");
        }
        hypotheses.add("Index memory H6: index_memory plus index_backup_memory per worker is 250 to 450 MiB in local, the whole index in every search instance, flat from W1 to W4. In grid it is (1 + min(1, N - 1)) x G / N, with G = 350 to 600 MiB for the whole grid index and N the workers: 350 to 600 at W1 and W2, 233 to 400 at W3 and 175 to 300 at W4 and W2P4. We expect G to be about 1.35 times the local copy, so grid holds less per worker than local at W3, W4 and W2P4");
        return new ComparisonExperiment(DESIGN_COMPARISON, hypotheses, trials);
    }

    public static ComparisonExperiment gridBackups() {
        return new ComparisonExperiment(GRID_BACKUPS, List.of(
                "Variant: design grid at W4 with TARANTINO_GRID_BACKUPS=0, against the W4 grid trials of design-comparison, which keep 1",
                "H1: index_throughput is 10 to 25 % higher without the backup, because each putAll no longer waits for a synchronous copy on another node, with the assumption of design-comparison that ingestion outruns indexing",
                "H2: index_backup_memory falls to 0, and index_memory plus index_backup_memory per worker halves, from 175 to 300 MiB to 90 to 150 MiB (design-comparison H6)",
                "H3: node_network_in_mib plus node_network_out_mib during ingestion and indexing fall 10 to 20 %, the share of the backups next to the document copies and the remote reads of books; node_network_in and node_network_out, in MiB/s, stay within 10 %, because the phase also shortens",
                "H4: search_latency_p95 and search_throughput stay within their 95 % intervals, because a search reads only the owners of its terms"),
                List.of(new Trial("backups-0", "grid", W4, true, Map.of("TARANTINO_GRID_BACKUPS", "0"))));
    }

    public static ComparisonExperiment docReplicas() {
        return new ComparisonExperiment(DOC_REPLICAS, List.of(
                "Variant: design local at W4 with TARANTINO_DOCUMENT_REPLICAS=1 and no search phases, against the W4 local trials of design-comparison, which keep 2; with the assumption of design-comparison that ingestion outruns indexing",
                "Corpus: 2,800 books in 1,179 MiB of the mirror, 430 KB per book on average, read from each node's own mirror, so with one copy a download crosses no network",
                "H1: document_bytes halves on every node, from about 590 MiB to about 295 MiB, since every book is stored once instead of twice",
                "H2: ingest_throughput is 10 to 30 % higher with one copy, because a book is DOWNLOADED without waiting for its PUT to another node: about 3.5 ms to send 430 KB at 1 Gb/s, plus that node's digest check and its two writes",
                "H3: node_network_out_mib summed over the nodes during ingestion and indexing falls by about 880 MiB: two copies send 1,179 MiB of copies and the half of the books an indexer does not hold, 590 MiB; one copy sends no copies but three quarters of the books to their indexers, 884 MiB. What MongoDB and Hazelcast send is the same in both",
                "H4: index_throughput and pipeline_throughput stay within their 95 % intervals: indexing sets the pace, and a remote read of 430 KB adds a few ms to each book"),
                List.of(new Trial("replicas-1", "local", W4, false, Map.of("TARANTINO_DOCUMENT_REPLICAS", "1"))));
    }

    public static ComparisonExperiment indexBatch() {
        return new ComparisonExperiment(INDEX_BATCH, List.of(
                "Variant: both designs at W4 with TARANTINO_INDEX_BATCH=100 and no search phases, against the W4 trials of design-comparison, which have 250; with the assumption of design-comparison that ingestion outruns indexing",
                "H1: with 250, local indexes 10 to 20 % more books/s than with 100, as Stage 2 measured 17 % on one host: 31 % fewer postings documents (1,850,575 against 2,687,611 entries) in fewer bulkWrites, each acknowledged by a majority. Grid gains 0 to 10 %, because reading and tokenizing, which cost the same per book, set its pace (design-comparison Indexing H2)",
                "H2: the time from a book's claim to its batch's publication, the indexing column of coordination.csv, grows 2.1 to 2.3 times in local and 2.3 to 2.5 times in grid with 250: 2.5 times the books at the rate of H1. time_to_publication changes by 1.17 / (1 + the gain of H1), since 250 publishes in about 3 rounds of four batches instead of 7: within 10 % in local, no difference in pairs.csv, and 6 to 17 % longer in grid",
                "H3: process_memory_max of the workers during ingestion and indexing is 50 to 150 MiB higher with 250, about 0.7 MB per book in flight, and no worker runs out of memory"),
                DESIGNS.stream().map(design -> new Trial("batch-100-design-" + design, design, W4, false, Map.of("TARANTINO_INDEX_BATCH", "100"))).toList());
    }

    private static void requireOneOf(String label, List<String> known, List<String> values) {
        if (values.isEmpty()) {
            throw new IllegalArgumentException("No " + label + " given");
        }
        values.stream().filter(value -> !known.contains(value)).findFirst().ifPresent(unknown -> {
            throw new IllegalArgumentException("Unknown " + label + " " + unknown + ", expected one of " + String.join(" ", known));
        });
        if (new HashSet<>(values).size() != values.size()) {
            throw new IllegalArgumentException("Repeated " + label + " in " + String.join(" ", values));
        }
    }
}
