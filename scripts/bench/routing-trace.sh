#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."
source cluster/lib.sh

readonly WRONG_USAGE=2
readonly CONFIGURATION=W3
readonly REPETITIONS="${TARANTINO_REPETITIONS:-3}"
readonly PHASE_TIMEOUT_SECONDS="${TARANTINO_PHASE_TIMEOUT_SECONDS:-1800}"
readonly CASE_TIMEOUT_SECONDS=300
readonly RUNS_DIR=benchmarks/runs
readonly BENCH=cluster/bench.sh
readonly WORKER_PORT=7000
readonly JOINING=n4
readonly LEAVING=n3
readonly MOVING=n2
readonly ROLES_WITHOUT_QUERY='{"roles":["crawler","indexer"]}'
readonly ROLES_ALL='{"roles":["crawler","indexer","query"]}'
readonly REQUIRED_SCRIPTS=(cluster/teardown.sh cluster/deploy.sh cluster/collect.sh cluster/sync-mirror.sh "$BENCH"
    scripts/chaos/start-process.sh scripts/chaos/kill-process.sh)

run_dir=""
load_pid=""
health_pid=""

fail_usage() {
    echo "Usage: $0 <local|grid> [--dry-run]" >&2
    exit "$WRONG_USAGE"
}

fail() {
    echo "routing-trace: $1" >&2
    exit 1
}

instant() {
    date -u +%Y-%m-%dT%H:%M:%SZ
}

state_hypotheses() {
    echo "H1: join_ready_seconds in local includes loading the whole index before /ready/query returns 200; in grid it stays below 5 s because the postings stay in the Hazelcast members"
    echo "H2: leave_propagation is bounded by TARANTINO_CHECK_SECONDS (2 s) plus the check's 1 s timeout plus one consul-template render; requests_failed_while_leaving stays near 0 because the gateway retries on another instance"
    echo "H3: recover_propagation matches join_propagation"
    echo "H4: the role move takes n2-w1 out of query_ready without stopping its process, and back in once it has the role query again"
    if [[ $1 == grid ]]; then
        echo "H5: in design grid, the join of n4-w1 and the leave of n3-w1 start partition migrations, whose migration_seconds and migration_latency_p95 against the 30 s before are recorded"
    fi
}

print_plan() {
    local design=$1
    state_hypotheses "$design"
    echo "Deploy: design $design at $CONFIGURATION with TARANTINO_CANDIDATES=mirror, so that $JOINING runs no worker, and wait until the corpus is PUBLISHED"
    echo "Load: bench fault-load, TARANTINO_FAULT_RATE requests per second in an open loop to the gateway of n1, and bench health"
    echo "Each case waits until every instance is ready (bench ready) and records its instants with bench trace; $REPETITIONS repetitions of:"
    echo "  join: start-process.sh $JOINING worker, then /health and /ready/query of $JOINING-w1"
    echo "  leave: kill-process.sh $LEAVING worker, until /ready/query of $LEAVING-w1 no longer answers 200"
    echo "  recover: start-process.sh $LEAVING worker, as join"
    echo "  role_move: PUT /control/workers/$MOVING-w1/roles without query, until Consul no longer reports it passing, then with the three roles, until /ready/query answers 200"
    echo "  then kill-process.sh $JOINING worker back to $CONFIGURATION, recorded and not counted"
    echo "Each join and recover closes once Consul reports the instance passing, each leave once it no longer does"
    echo "End, whatever happened: the load stops, cluster/collect.sh, bench manifest finish, and bench trace writes trace.csv, routing.csv and its measures in summary.csv"
}

require_inputs() {
    local script
    for script in "${REQUIRED_SCRIPTS[@]}"; do
        [[ -x $script ]] || fail "$script is missing or not executable"
    done
    [[ -f $INVENTORY ]] || fail "$INVENTORY is missing: start a session first"
    cluster/sync-mirror.sh --check < /dev/null || fail "the mirror of some node does not match $CORPUS_CHECKSUMS"
}

endpoint_of() {
    echo "$(node_address "$1"):$WORKER_PORT"
}

wait_ready() {
    "$BENCH" ready "$TARANTINO_OPERATIONAL_URL" "$PHASE_TIMEOUT_SECONDS" < /dev/null \
        || fail "not every instance was ready within $PHASE_TIMEOUT_SECONDS s, so the next case cannot start"
}

open_case() {
    local kind=$1 repetition=$2 counted=$3 node=$4
    wait_ready
    echo "Case $kind of $node-w1, repetition $repetition, at $(instant)"
    "$BENCH" trace command "$run_dir" "$kind" "$repetition" "$counted" "$node-w1" "$(endpoint_of "$node")" < /dev/null \
        || fail "bench trace could not open the case"
}

await_instance() {
    "$BENCH" trace await "$run_dir" "$1" "$CASE_TIMEOUT_SECONDS" < /dev/null || echo "The instance never became $1 at $(instant)"
}

close_case() {
    "$BENCH" trace close "$run_dir" < /dev/null || fail "bench trace could not close the case"
}

join_case() {
    local kind=$1 repetition=$2 node=$3
    open_case "$kind" "$repetition" true "$node"
    scripts/chaos/start-process.sh "$node" worker < /dev/null || fail "start-process.sh $node worker failed"
    await_instance health
    await_instance ready
    await_instance passing
    close_case
}

leave_case() {
    local repetition=$1 counted=$2 node=$3
    open_case leave "$repetition" "$counted" "$node"
    scripts/chaos/kill-process.sh "$node" worker < /dev/null || fail "kill-process.sh $node worker failed"
    await_instance unready
    await_instance critical
    close_case
}

put_roles() {
    curl -fsS -X PUT -H 'Content-Type: application/json' -d "$2" \
        "$TARANTINO_OPERATIONAL_URL/control/workers/$1/roles" > /dev/null < /dev/null
}

role_move_case() {
    local repetition=$1
    open_case role_move "$repetition" true "$MOVING"
    put_roles "$MOVING-w1" "$ROLES_WITHOUT_QUERY" || fail "the roles of $MOVING-w1 could not be changed"
    await_instance critical
    "$BENCH" trace rejoin "$run_dir" < /dev/null || fail "bench trace could not record the second command"
    put_roles "$MOVING-w1" "$ROLES_ALL" || fail "the roles of $MOVING-w1 could not be given back"
    await_instance ready
    await_instance passing
    close_case
}

start_load() {
    echo "Load at $(instant): the open-loop load to $TARANTINO_PUBLIC_URL and bench health"
    "$BENCH" fault-load "$run_dir" "$TARANTINO_PUBLIC_URL" &
    load_pid=$!
    "$BENCH" health "$run_dir" &
    health_pid=$!
}

stop_in_order() {
    local pid=$1
    if [[ -n $pid ]] && kill -0 "$pid" 2> /dev/null; then
        pkill -TERM -P "$pid" 2> /dev/null || true
        kill -TERM "$pid" 2> /dev/null || true
        wait "$pid" 2> /dev/null || echo "The process $pid ended with an error while stopping"
    fi
}

stop_load() {
    stop_in_order "$load_pid"
    stop_in_order "$health_pid"
    load_pid=""
    health_pid=""
}

measure() {
    local design=$1 run_id outcome=0
    require_inputs
    run_id=$("$BENCH" manifest start "$RUNS_DIR" "routing-trace-$design" 0 -- "$0" "$design" < /dev/null | tr -d '\r' | tail -n 1) \
        || fail "bench manifest start failed"
    run_dir=$RUNS_DIR/$run_id
    trace_run "$design" 2>&1 | tee -a "$run_dir/log.txt" || outcome=1
    finish_run "$design" 2>&1 | tee -a "$run_dir/log.txt" || outcome=1
    return "$outcome"
}

finish_run() {
    echo "End at $(instant): the logs are collected, the run closed, and bench trace puts it on one timeline"
    cluster/collect.sh "$run_dir" < /dev/null || echo "collect.sh did not copy every log"
    "$BENCH" manifest finish "$run_dir" < /dev/null || echo "bench manifest finish failed"
    "$BENCH" trace "$run_dir" "$1" < /dev/null
}

trace_run() {
    local design=$1 repetition
    trap stop_load EXIT
    state_hypotheses "$design"
    echo "Deploy at $(instant): design $design at $CONFIGURATION"
    cluster/teardown.sh < /dev/null || fail "teardown failed"
    TARANTINO_CANDIDATES=mirror cluster/deploy.sh "$design" "$CONFIGURATION" < /dev/null || fail "deploy failed"
    export_lab_defaults
    "$BENCH" wait PUBLISHED "$(corpus_books)" "$PHASE_TIMEOUT_SECONDS" < /dev/null \
        || fail "the corpus was not published within $PHASE_TIMEOUT_SECONDS s"
    start_load
    for (( repetition = 1; repetition <= REPETITIONS; repetition++ )); do
        join_case join "$repetition" "$JOINING"
        leave_case "$repetition" true "$LEAVING"
        join_case recover "$repetition" "$LEAVING"
        role_move_case "$repetition"
        leave_case "$repetition" false "$JOINING"
    done
    echo "Cases done at $(instant): the load stops"
    stop_load
}

main() {
    [[ $REPETITIONS =~ ^[1-9][0-9]*$ ]] || fail_usage
    (( $# == 1 || $# == 2 )) || fail_usage
    case $1 in
        local | grid) ;;
        *) fail_usage ;;
    esac
    if (( $# == 2 )); then
        [[ $2 == --dry-run ]] || fail_usage
        print_plan "$1"
        return
    fi
    measure "$1"
}

main "$@"
