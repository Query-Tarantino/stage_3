#!/usr/bin/env bash

source scripts/chaos/node.sh

readonly WRONG_USAGE=2
readonly NOT_COUNTED=1
readonly RUNS_DIR=benchmarks/runs
readonly TRANCHE1_CANDIDATES=tranche1_ids.txt
readonly TRANCHE2=workload/tranche2_ids.txt
readonly TRANCHE1_BOOKS=2000
readonly BOOKS_BEFORE_FAULT=200
readonly INGEST_RETRY_SECONDS=1
readonly INGEST_TIMEOUT_SECONDS=10
readonly FAULT_SECONDS=${TARANTINO_FAULT_SECONDS:-120}

load_pid=""
health_pid=""
record_pid=""
ingest_pid=""

fail_usage() {
    echo "Usage: $0 <local|grid> [--dry-run | --run <1 to $RUNS_PER_DESIGN>]" >&2
    exit "$WRONG_USAGE"
}

print_scenario_row() {
    local stopped="${STOPPED_NODES[*]}"
    [[ $FAILURE_KIND == process ]] && stopped="the $STOPPED_PROCESS process of ${STOPPED_NODES[*]}"
    echo "Scenario: $SCENARIO at $CONFIGURATION; stops $stopped at the same instant, failure kind $FAILURE_KIND; they host $HOSTED; within the declared tolerance: $WITHIN_TOLERANCE; runs per design: $RUNS_PER_DESIGN"
}

fault_commands() {
    local node verb=$1
    for node in "${STOPPED_NODES[@]}"; do
        if [[ $FAILURE_KIND == process ]]; then
            printf 'scripts/chaos/%s-process.sh %s %s; ' "$verb" "$node" "$STOPPED_PROCESS"
        else
            printf 'scripts/chaos/%s-node.sh %s; ' "$verb" "$node"
        fi
    done
}

print_steps() {
    local design=$1 fault restore
    fault=$(fault_commands "$(fault_verb)")
    restore=$(fault_commands "$(restore_verb)")
    echo "Step 1: cluster/teardown.sh, cluster/deploy.sh $design $CONFIGURATION with TARANTINO_CANDIDATES=tranche1_ids.txt; wait for the 2,000 books PUBLISHED and every alive worker with the role query ready on one index version; checks equivalence workload/expected/tranche1-queries.json and bench integrity, or the run stops and does not count"
    echo "Step 2: bench fault-load, TARANTINO_FAULT_RATE requests per second in an open loop to the gateway of n1, one in five a probe of workload/expected/probes.json, with bench health and bench record"
    echo "Step 3: POST /ingest/{book_id} for the 800 books of workload/tranche2_ids.txt; once 200 are PUBLISHED, bench held into held.json, then failed_at and ${fault%; }"
    echo "Step 4: the nodes stay stopped together for TARANTINO_FAULT_SECONDS"
    echo "Step 5: restored_at and ${restore%; }"
    echo "Step 6: wait for the declared recovery condition: both tranches PUBLISHED, every alive worker with the role query ready on the index version of GET /index/status, under_replicated 0, and 30 s of ended load without a failure or a timeout"
    echo "Step 7: the load, bench health and bench record stop, then bench integrity, checks equivalence workload/expected/corpus-queries.json on every instance, and placement/<worker>-recovered.json"
    echo "Step 8: cluster/collect.sh <run dir>, bench integrity <run dir> work adds the work checks to integrity.json, bench availability <run dir> into timeline.csv and summary.csv, and bench usage <run dir> adds each node's resource use per period"
}

print_expectations() {
    print_scenario_row
    echo "Expected behaviour in design $1 (SPEC 8.3): $(expected_behaviour "$1")"
    echo "Bounds with cluster/timing.env: $(expected_bounds "$1")"
}

open_run() {
    local design=$1 repetition=$2 run_id
    run_id=$(cluster/bench.sh manifest start "$RUNS_DIR" "$SCENARIO-$design-r$repetition" 0 -- \
        "scripts/chaos/$SCENARIO.sh" "$design" | tr -d '\r' | tail -n 1)
    echo "$RUNS_DIR/$run_id"
}

on_every_stopped_node() {
    local verb=$1 node pids=()
    for node in "${STOPPED_NODES[@]}"; do
        if [[ $FAILURE_KIND == process ]]; then
            "scripts/chaos/$verb-process.sh" "$node" "$STOPPED_PROCESS" &
        else
            "scripts/chaos/$verb-node.sh" "$node" &
        fi
        pids+=("$!")
    done
    wait "${pids[@]}"
}

fault_verb() {
    [[ $FAILURE_KIND == pause ]] && echo pause || echo kill
}

restore_verb() {
    case $FAILURE_KIND in
        pause) echo resume ;;
        process) echo start ;;
        *) echo restore ;;
    esac
}

stop_in_order() {
    local pid=$1
    if [[ -n $pid ]] && kill -0 "$pid" 2>/dev/null; then
        pkill -TERM -P "$pid" 2>/dev/null || true
        kill -TERM "$pid" 2>/dev/null || true
        wait "$pid" 2>/dev/null || echo "The process $pid ended with an error while stopping"
    fi
}

stop_background() {
    stop_in_order "$ingest_pid"
    stop_in_order "$load_pid"
    stop_in_order "$health_pid"
    stop_in_order "$record_pid"
    ingest_pid=""
    load_pid=""
    health_pid=""
    record_pid=""
}

healthy_baseline() {
    local design=$1 run_dir=$2
    echo "Step 1 at $(instant): a fresh deployment of design $design at $CONFIGURATION with tranche 1"
    cluster/teardown.sh         && TARANTINO_CANDIDATES=$TRANCHE1_CANDIDATES cluster/deploy.sh "$design" "$CONFIGURATION"         && cluster/bench.sh fault "$run_dir" baseline \
        && cluster/checks.sh equivalence workload/expected/tranche1-queries.json --output "$run_dir/equivalence/baseline.json" \
        && cluster/bench.sh integrity "$run_dir" \
        && cluster/bench.sh placement "$run_dir" baseline
}

start_load() {
    local run_dir=$1
    echo "Step 2 at $(instant): the open-loop load to $TARANTINO_PUBLIC_URL, bench health and bench record"
    cluster/bench.sh fault-load "$run_dir" "$TARANTINO_PUBLIC_URL" &
    load_pid=$!
    cluster/bench.sh health "$run_dir" &
    health_pid=$!
    cluster/bench.sh record "$run_dir" < /dev/null &
    record_pid=$!
}

ingest_until_accepted() {
    local book_id
    while read -r book_id; do
        [[ -n $book_id ]] || continue
        until curl -fsS --max-time "$INGEST_TIMEOUT_SECONDS" -o /dev/null -X POST "$TARANTINO_OPERATIONAL_URL/ingest/$book_id" < /dev/null; do
            sleep "$INGEST_RETRY_SECONDS"
        done
    done < <(tr -d '\r' < "$TRANCHE2")
}

inject_fault_with_work_in_flight() {
    local run_dir=$1
    echo "Step 3 at $(instant): tranche 2 one book after another"
    ingest_until_accepted &
    ingest_pid=$!
    cluster/bench.sh wait PUBLISHED "$((TRANCHE1_BOOKS + BOOKS_BEFORE_FAULT))" "$PHASE_TIMEOUT_SECONDS"
    cluster/bench.sh held "$run_dir" "$TARANTINO_OPERATIONAL_URL" "${STOPPED_NODES[@]}"
    cluster/bench.sh fault "$run_dir" failed
    on_every_stopped_node "$(fault_verb)"
}

restore_after_window() {
    local run_dir=$1
    echo "Step 4 at $(instant): ${STOPPED_NODES[*]} stay down together for $FAULT_SECONDS s"
    sleep "$FAULT_SECONDS"
    echo "Step 5 at $(instant): the restore"
    cluster/bench.sh fault "$run_dir" restored
    on_every_stopped_node "$(restore_verb)"
}

wait_for_recovery() {
    local run_dir=$1
    echo "Step 6 at $(instant): waiting for the declared recovery condition"
    cluster/bench.sh fault "$run_dir" recovered \
        || echo "Step 6: the recovery condition never held within $PHASE_TIMEOUT_SECONDS s, so recovered_at stays null"
}

final_checks() {
    local run_dir=$1
    echo "Step 7 at $(instant): the load, bench health and bench record stop, then integrity, equivalence on every instance and the placement"
    stop_background
    cluster/bench.sh integrity "$run_dir" || echo "Step 7: bench integrity found data loss, a result of this run"
    cluster/checks.sh equivalence workload/expected/corpus-queries.json --output "$run_dir/equivalence/recovered.json" \
        || echo "Step 7: checks equivalence failed, a result of this run"
    cluster/bench.sh placement "$run_dir" recovered || echo "Step 7: not every worker gave its placement"
}

collect() {
    local run_dir=$1
    echo "Step 8 at $(instant): the run is collected"
    cluster/collect.sh "$run_dir"
    cluster/bench.sh integrity "$run_dir" work || echo "Step 8: bench integrity work found data loss, a result of this run"
    cluster/bench.sh availability "$run_dir" || echo "Step 8: bench availability refused the run: the load did not stop cleanly"
    cluster/bench.sh usage "$run_dir" || echo "Step 8: bench usage found no resource use of this run"
    cluster/bench.sh manifest finish "$run_dir"
}

fault_run() {
    local design=$1 run_dir=$2
    trap stop_background EXIT
    print_expectations "$design"
    cluster/bench.sh fault "$run_dir" start "$SCENARIO" "$design" "$CONFIGURATION" "$FAILURE_KIND" "${WITHIN_TOLERANCE%%,*}" \
        "${STOPPED_NODES[@]}"
    if ! healthy_baseline "$design" "$run_dir"; then
        echo "Step 1: the baseline is not healthy, so $run_dir stops here and does not count"
        cluster/collect.sh "$run_dir"
        cluster/bench.sh manifest finish "$run_dir"
        return "$NOT_COUNTED"
    fi
    start_load "$run_dir"
    inject_fault_with_work_in_flight "$run_dir"
    restore_after_window "$run_dir"
    wait_for_recovery "$run_dir"
    final_checks "$run_dir"
    collect "$run_dir"
}

run_repetitions() {
    local design=$1 first=$2 last=$3 repetition run_dir
    require_inventory
    export_cluster_environment
    for (( repetition = first; repetition <= last; repetition++ )); do
        run_dir=$(open_run "$design" "$repetition")
        echo "Opened run $(basename "$run_dir") for $SCENARIO in design $design, run $repetition of $RUNS_PER_DESIGN"
        fault_run "$design" "$run_dir" 2>&1 | tee -a "$run_dir/log.txt"
    done
}

is_repetition() {
    [[ $1 =~ ^[1-9][0-9]*$ ]] && (( $1 <= RUNS_PER_DESIGN ))
}

run_scenario() {
    case "$#:${2:-}" in
        1:) ;;
        2:--dry-run) ;;
        3:--run) is_repetition "$3" || fail_usage ;;
        *) fail_usage ;;
    esac
    case $1 in
        local | grid) ;;
        *) fail_usage ;;
    esac
    case ${2:-} in
        --dry-run)
            print_expectations "$1"
            print_steps "$1"
            ;;
        --run) run_repetitions "$1" "$3" "$3" ;;
        *) run_repetitions "$1" 1 "$RUNS_PER_DESIGN" ;;
    esac
}
