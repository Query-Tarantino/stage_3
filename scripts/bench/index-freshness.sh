#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."

readonly WRONG_USAGE=2
readonly BOOKS=30
readonly MAX_BOOKS_WITH_TERM=100
readonly POLL_MILLIS=10
readonly GIVE_UP_SECONDS=60
readonly CONFIGURATION=W4
readonly CANDIDATES=tranche1_ids.txt
readonly TRANCHE_1=workload/$CANDIDATES
readonly TRANCHE_2=workload/tranche2_ids.txt
readonly BOOK_TERMS=workload/expected/book-terms.json
readonly CORPUS_SHA=workload/corpus.sha256
readonly PUBLISH_TIMEOUT_SECONDS=1800
readonly OPERATIONAL_PORT=8081
readonly RUNS_DIR=benchmarks/runs
readonly WORKLOAD=workload
readonly INVENTORY=cluster/inventory.env
readonly BENCH=cluster/bench.sh
readonly CLUSTER_SCRIPTS=(cluster/teardown.sh cluster/deploy.sh cluster/collect.sh cluster/sync-mirror.sh "$BENCH")

fail_usage() {
    echo "Usage: $0 <local|grid> [--dry-run]" >&2
    exit "$WRONG_USAGE"
}

fail() {
    echo "index-freshness: $1" >&2
    exit 1
}

state_hypotheses() {
    case $1 in
        local)
            echo "H1: index_freshness has a p50 of 100 to 400 ms and a p95 under 1 s: after BatchPublished every instance reads the batch's postings, about 6,000 one-posting documents for one book, and its metadata from MongoDB, which load_ms of its snapshot line shows, before its state changes. Stage 2 has no measure of this case, because its query never loaded postings"
            echo "H2: index_freshness_all has a p95 under 1.5 s, the slowest of the four instances to load"
            ;;
        grid)
            echo "H1: index_freshness has a p50 of 20 to 60 ms and a p95 under 150 ms: the entries are in the grid before the batch is published, so an instance only reads the batch document and the book's metadata entry, and load_ms is 0. Stage 2's query, which also read only batch ids on a refresh, showed a batch 37 ms after its publication at p50 and 54 ms at p95, on one host, plus here the 10 ms of the polling"
            echo "H2: index_freshness_all has a p95 under 200 ms"
            ;;
    esac
    echo "H3: freshness_failures is 0; a lost BatchPublished would add at most TARANTINO_SNAPSHOT_SECONDS, 2 s, to that book"
}

print_plan() {
    local design=$1
    state_hypotheses "$design"
    echo "Deploy: design $design at $CONFIGURATION with TARANTINO_CANDIDATES=$CANDIDATES, and wait for tranche 1 to be published"
    echo "Books: the first $BOOKS of $TRANCHE_2 whose term in $BOOK_TERMS is in at most $MAX_BOOKS_WITH_TERM books, one at a time"
    echo "Each book: the eligible backends from GET /ready/query; POST /ingest through the gateway of n1; GET /index/status/{book_id} every $POLL_MILLIS ms until PUBLISHED; GET /search?q=<term>&limit=100 at each eligible backend every $POLL_MILLIS ms until the book is in the answer, or not_visible after $GIVE_UP_SECONDS s"
}

require_inputs() {
    local script file
    for script in "${CLUSTER_SCRIPTS[@]}"; do
        [[ -x $script ]] || fail "$script is missing or not executable"
    done
    for file in "$INVENTORY" "$TRANCHE_1" "$TRANCHE_2" "$BOOK_TERMS"; do
        [[ -f $file ]] || fail "$file is missing"
    done
    operational_gateway > /dev/null 2>&1 || fail "$INVENTORY gives no TARANTINO_ADDRESS_n1"
    cluster/sync-mirror.sh --check < /dev/null || fail "the mirror of some node does not match $CORPUS_SHA"
}

operational_gateway() {
    local address
    address=$(sed -n 's/^TARANTINO_ADDRESS_n1=//p' "$INVENTORY" | tail -n 1 | tr -d "\"'\r")
    [[ -n $address ]] && echo "http://$address:$OPERATIONAL_PORT"
}

measure() {
    local design=$1 gateway run_id run_dir
    require_inputs
    gateway=$(operational_gateway)
    cluster/teardown.sh < /dev/null || fail "teardown failed"
    TARANTINO_CANDIDATES=$CANDIDATES cluster/deploy.sh "$design" "$CONFIGURATION" < /dev/null || fail "deploy failed"
    run_id=$("$BENCH" manifest start "$RUNS_DIR" "index-freshness-$design" 0 -- "$0" "$design" < /dev/null) \
        || fail "bench manifest start failed"
    run_dir=$RUNS_DIR/$run_id
    run_steps "$design" "$run_dir" "$gateway" 2>&1 | tee -a "$run_dir/log.txt"
}

run_steps() {
    local design=$1 run_dir=$2 gateway=$3 exit_code=0
    print_plan "$design"
    time_updates "$run_dir" "$gateway" || exit_code=$?
    if ! cluster/collect.sh "$run_dir" < /dev/null; then
        echo "index-freshness: collect.sh did not copy every log" >&2
        exit_code=1
    fi
    "$BENCH" manifest finish "$run_dir" < /dev/null || echo "index-freshness: bench manifest finish failed" >&2
    return "$exit_code"
}

time_updates() {
    local run_dir=$1 gateway=$2
    echo "Corpus: cluster/sync-mirror.sh --check found every node's mirror matching $CORPUS_SHA before the deployment"
    "$BENCH" wait PUBLISHED "$(grep -c '[0-9]' "$TRANCHE_1")" "$PUBLISH_TIMEOUT_SECONDS" < /dev/null \
        || { echo "index-freshness: tranche 1 was not published within $PUBLISH_TIMEOUT_SECONDS s" >&2; return 1; }
    "$BENCH" freshness "$run_dir" "$gateway" "$WORKLOAD" < /dev/null
}

main() {
    (( $# == 1 || $# == 2 )) || fail_usage
    [[ $1 == local || $1 == grid ]] || fail_usage
    if (( $# == 2 )); then
        [[ $2 == --dry-run ]] || fail_usage
        print_plan "$1"
        return 0
    fi
    measure "$1"
}

main "$@"
