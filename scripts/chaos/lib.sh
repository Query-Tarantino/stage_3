#!/usr/bin/env bash

source scripts/chaos/node.sh

readonly WRONG_USAGE=2
readonly NOT_COUNTED=1
readonly RUNS_DIR=benchmarks/runs
readonly RESOURCES=cluster/resources.env
readonly TRANCHE1_CANDIDATES=tranche1_ids.txt
readonly TRANCHE2=workload/tranche2_ids.txt
readonly TRANCHE1_BOOKS=2000
readonly BOOKS_BEFORE_FAULT=200
readonly LOAD_NODE=n1
readonly OPERATIONS_PORT=8081
readonly DEFAULT_PUBLIC_PORT=80
readonly MONGO_NODES=(n1 n2 n3)
readonly MONGO_PORT=27017
readonly REPLICA_SET=tarantino-rs
readonly INGEST_RETRY_SECONDS=1
readonly INGEST_TIMEOUT_SECONDS=10
readonly FAULT_SECONDS=${TARANTINO_FAULT_SECONDS:-120}
readonly PHASE_TIMEOUT_SECONDS=${TARANTINO_PHASE_TIMEOUT_SECONDS:-1800}

load_pid=""
health_pid=""
ingest_pid=""

fail_usage() {
    echo "Usage: $0 <local|grid> [--dry-run]" >&2
    exit "$WRONG_USAGE"
}

print_scenario_row() {
    echo "Scenario: $SCENARIO at $CONFIGURATION; stops ${STOPPED_NODES[*]} at the same instant, failure kind $FAILURE_KIND; they host $HOSTED; within the declared tolerance: $WITHIN_TOLERANCE; runs per design: $RUNS_PER_DESIGN"
}

fault_commands() {
    local node verb=$1
    for node in "${STOPPED_NODES[@]}"; do
        printf 'scripts/chaos/%s-node.sh %s; ' "$verb" "$node"
    done
}

print_steps() {
    local design=$1 fault restore
    if [[ $FAILURE_KIND == pause ]]; then
        fault=$(fault_commands pause)
        restore=$(fault_commands resume)
    else
        fault=$(fault_commands kill)
        restore=$(fault_commands restore)
    fi
    echo "Step 1: cluster/teardown.sh, cluster/deploy.sh $design $CONFIGURATION with TARANTINO_CANDIDATES=tranche1_ids.txt; wait for the 2,000 books PUBLISHED and every alive worker with the role query ready on one index version; checks equivalence workload/expected/tranche1-queries.json and bench integrity, or the run stops and does not count"
    echo "Step 2: bench fault-load, TARANTINO_FAULT_RATE requests per second in an open loop to the gateway of n1, one in five a probe of workload/expected/probes.json"
    echo "Step 3: POST /ingest/{book_id} for the 800 books of workload/tranche2_ids.txt; once 200 are PUBLISHED, bench held into held.json, then failed_at and ${fault%; }"
    echo "Step 4: the nodes stay stopped together for TARANTINO_FAULT_SECONDS"
    echo "Step 5: restored_at and ${restore%; }"
    echo "Step 6: wait for the declared recovery condition: both tranches PUBLISHED, every alive worker with the role query ready on the index version of GET /index/status, under_replicated 0, and 30 s of ended load without a failure or a timeout"
    echo "Step 7: bench integrity, checks equivalence workload/expected/corpus-queries.json on every instance, and placement/<worker>-recovered.json"
    echo "Step 8: the load stops, cluster/collect.sh <run dir>, and bench availability <run dir> into timeline.csv and summary.csv"
}

print_expectations() {
    print_scenario_row
    echo "Expected behaviour in design $1 (SPEC 8.3): $(expected_behaviour "$1")"
    echo "Bounds with cluster/timing.env: $(expected_bounds "$1")"
}

resource_value() {
    [[ -f $RESOURCES ]] || return 0
    sed -n "s/^${1}=//p" "$RESOURCES" | tail -n 1 | tr -d '"'"'\r"
}

mongo_members() {
    local node members=()
    for node in "${MONGO_NODES[@]}"; do
        members+=("$(inventory_value "TARANTINO_ADDRESS_${node}"):$MONGO_PORT")
    done
    local IFS=,
    echo "${members[*]}"
}

export_cluster_environment() {
    local load_address public_port
    load_address=$(inventory_value "TARANTINO_ADDRESS_${LOAD_NODE}")
    public_port=$(resource_value TARANTINO_PUBLIC_PORT)
    export TARANTINO_PUBLIC_URL="http://$load_address:${public_port:-$DEFAULT_PUBLIC_PORT}"
    export TARANTINO_OPERATIONAL_URL="http://$load_address:$OPERATIONS_PORT"
    export TARANTINO_MONGO_URI="mongodb://$(mongo_members)/?replicaSet=$REPLICA_SET&w=majority"
    export TARANTINO_WORKLOAD=workload
    export TARANTINO_PHASE_TIMEOUT_SECONDS=$PHASE_TIMEOUT_SECONDS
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
        "scripts/chaos/$verb-node.sh" "$node" &
        pids+=("$!")
    done
    wait "${pids[@]}"
}

fault_verb() {
    [[ $FAILURE_KIND == pause ]] && echo pause || echo kill
}

restore_verb() {
    [[ $FAILURE_KIND == pause ]] && echo resume || echo restore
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
    ingest_pid=""
    load_pid=""
    health_pid=""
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
    echo "Step 2 at $(instant): the open-loop load to $TARANTINO_PUBLIC_URL and bench health"
    cluster/bench.sh fault-load "$run_dir" "$TARANTINO_PUBLIC_URL" &
    load_pid=$!
    cluster/bench.sh health "$run_dir" &
    health_pid=$!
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
    echo "Step 7 at $(instant): integrity, equivalence on every instance and the placement"
    cluster/bench.sh integrity "$run_dir" || echo "Step 7: bench integrity found data loss, a result of this run"
    cluster/checks.sh equivalence workload/expected/corpus-queries.json --output "$run_dir/equivalence/recovered.json" \
        || echo "Step 7: checks equivalence failed, a result of this run"
    cluster/bench.sh placement "$run_dir" recovered || echo "Step 7: not every worker gave its placement"
}

collect() {
    local run_dir=$1
    echo "Step 8 at $(instant): the load stops and the run is collected"
    stop_background
    cluster/collect.sh "$run_dir"
    cluster/bench.sh availability "$run_dir" || echo "Step 8: bench availability refused the run: the load did not stop cleanly"
    cluster/bench.sh manifest finish "$run_dir"
}

fault_run() {
    local design=$1 run_dir=$2
    trap stop_background EXIT
    print_expectations "$design"
    cluster/bench.sh fault "$run_dir" start "$SCENARIO" "$design" "$CONFIGURATION" "$FAILURE_KIND" "$WITHIN_TOLERANCE" \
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

run_every_repetition() {
    local design=$1 repetition run_dir
    require_inventory
    export_cluster_environment
    for (( repetition = 1; repetition <= RUNS_PER_DESIGN; repetition++ )); do
        run_dir=$(open_run "$design" "$repetition")
        echo "Opened run $(basename "$run_dir") for $SCENARIO in design $design, run $repetition of $RUNS_PER_DESIGN"
        fault_run "$design" "$run_dir" 2>&1 | tee -a "$run_dir/log.txt"
    done
}

run_scenario() {
    if (( $# < 1 || $# > 2 )) || [[ $# == 2 && $2 != --dry-run ]]; then
        fail_usage
    fi
    case $1 in
        local | grid) ;;
        *) fail_usage ;;
    esac
    if (( $# == 2 )); then
        print_expectations "$1"
        print_steps "$1"
        return
    fi
    run_every_repetition "$1"
}
