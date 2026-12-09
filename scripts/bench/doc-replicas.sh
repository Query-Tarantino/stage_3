#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."

source scripts/bench/comparison-block.sh

state_hypotheses() {
    echo "Variant: design local at W4 with TARANTINO_DOCUMENT_REPLICAS=1 and no search phases, against the W4 local trials of design-comparison, which keep 2; with the assumption of design-comparison that ingestion outruns indexing"
    echo "Corpus: 2,800 books in 1,179 MiB of the mirror, 430 KB per book on average, read from each node's own mirror, so with one copy a download crosses no network"
    echo "H1: document_bytes halves on every node, from about 590 MiB to about 295 MiB, since every book is stored once instead of twice"
    echo "H2: ingest_throughput is 10 to 30 % higher with one copy, because a book is DOWNLOADED without waiting for its PUT to another node: about 3.5 ms to send 430 KB at 1 Gb/s, plus that node's digest check and its two writes"
    echo "H3: node_network_out_mib summed over the nodes during ingestion and indexing falls by about 880 MiB: two copies send 1,179 MiB of copies and the half of the books an indexer does not hold, 590 MiB; one copy sends no copies but three quarters of the books to their indexers, 884 MiB. What MongoDB and Hazelcast send is the same in both"
    echo "H4: index_throughput and pipeline_throughput stay within their 95 % intervals: indexing sets the pace, and a remote read of 430 KB adds a few ms to each book"
}

trials() {
    local repetition
    for repetition in $(repetitions); do
        echo "replicas-1-rep-$repetition local W4 $WITHOUT_SEARCH TARANTINO_DOCUMENT_REPLICAS=1"
    done
}

main() {
    read_block_flags "$@"
    run_block doc-replicas "$@"
}

main "$@"
