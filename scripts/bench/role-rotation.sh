#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."
source scripts/chaos/node.sh

readonly WRONG_USAGE=2
readonly RUNS_DIR=benchmarks/runs
readonly CONFIGURATION=W4
readonly NODES=(n1 n2 n3 n4)
readonly ASSIGNMENTS=("[crawler]" "[indexer]" "[query]" "[]")
readonly BOOKS_PER_ROUND=100
readonly SEARCHES_PER_ROUND=100

fail_usage() {
    echo "Usage: $0 <local|grid> [--dry-run]" >&2
    exit "$WRONG_USAGE"
}

state_hypotheses() {
    echo "H1: matrix.csv has no empty cell: each of the 4 workers has an ingestion, an indexing and a search, 12 cells, each with its evidence_id, its instant and the log file and line where it is"
    echo "H2: after each PUT /control/workers/{worker_id}/roles, the worker reports the new list in roles_active within 4 s, two beats of TARANTINO_WORKER_HEARTBEAT_SECONDS, without a restart: its started_at in GET /control/workers is the same in all four rounds"
    echo "H3: in each round all the work of a task is its assignee's: one worker downloads the $BOOKS_PER_ROUND books, one publishes every one of their batches and one answers the $SEARCHES_PER_ROUND searches, and the other three count 0 for that task"
    case $1 in
        local)
            echo "H4: each round publishes its $BOOKS_PER_ROUND books in under 30 s: one crawler with its download threads, and one indexer whose batches close on the 5 s TARANTINO_BATCH_TIMEOUT_SECONDS of cluster/timing.env, since $BOOKS_PER_ROUND books are fewer than 250"
            ;;
        grid)
            echo "H4: each round publishes its $BOOKS_PER_ROUND books in under 30 s, as in local"
            echo "H5: in every round the task lines of the traced searches name all four workers, the one with no role included: every worker is a Hazelcast data member whatever its roles (SPEC 13.3), so it owns about a quarter of the terms and runs their TermPostingsTask"
            ;;
    esac
}

print_round() {
    local round=$1 index first_book
    first_book=$((BOOKS_PER_ROUND * round + 1))
    for index in "${!NODES[@]}"; do
        echo "Round $round: ${NODES[index]}-w1 gets ${ASSIGNMENTS[(index + round) % ${#ASSIGNMENTS[@]}]}"
    done
    echo "Round $round: once every worker reports it in roles_active, POST /ingest/{book_id} for books $first_book to $((first_book + BOOKS_PER_ROUND - 1)) of workload/tranche1_ids.txt, wait until they are PUBLISHED, then $SEARCHES_PER_ROUND searches of workload/queries.txt with X-Tarantino-Trace: 1 through the gateway of n1"
}

print_plan() {
    local design=$1 round
    state_hypotheses "$design"
    echo "Deploy: design $design at W4 with TARANTINO_CANDIDATES=none, and an empty list of roles for every worker"
    for (( round = 0; round < ${#ASSIGNMENTS[@]}; round++ )); do
        print_round "$round"
    done
    echo "Then: bench matrix into matrix.csv, which fails on an empty cell, and the supporting infrastructure apart, from manifest.json"
}

open_run() {
    local design=$1 run_id
    run_id=$(cluster/bench.sh manifest start "$RUNS_DIR" "role-rotation-$design" 0 -- scripts/bench/role-rotation.sh "$design"         | tr -d '\r' | tail -n 1)
    echo "$RUNS_DIR/$run_id"
}

rotate() {
    local design=$1 run_dir=$2 round
    state_hypotheses "$design"
    echo "Deploy at $(instant): design $design at $CONFIGURATION with TARANTINO_CANDIDATES=none"
    cluster/teardown.sh
    TARANTINO_CANDIDATES=none cluster/deploy.sh "$design" "$CONFIGURATION"
    cluster/bench.sh role-rotation clear
    for (( round = 0; round < ${#ASSIGNMENTS[@]}; round++ )); do
        print_round "$round"
        echo "Round $round starts at $(instant)"
        cluster/bench.sh role-rotation "$round"
    done
    echo "Collect at $(instant)"
    cluster/collect.sh "$run_dir"
    cluster/bench.sh matrix "$run_dir"
}

run_rotation() {
    local design=$1 run_dir outcome=0
    require_inventory
    export_cluster_environment
    run_dir=$(open_run "$design")
    echo "Opened run $(basename "$run_dir")"
    rotate "$design" "$run_dir" 2>&1 | tee -a "$run_dir/log.txt" || outcome=$?
    cluster/bench.sh manifest finish "$run_dir"
    return "$outcome"
}

main() {
    if (( $# < 1 || $# > 2 )) || [[ $# == 2 && $2 != --dry-run ]]; then
        fail_usage
    fi
    case $1 in
        local | grid) ;;
        *) fail_usage ;;
    esac
    if (( $# == 2 )); then
        print_plan "$1"
        return
    fi
    run_rotation "$1"
}

main "$@"
