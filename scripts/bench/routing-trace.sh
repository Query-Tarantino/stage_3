#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."

readonly WRONG_USAGE=2
readonly DEFAULT_REPETITIONS="${TARANTINO_REPETITIONS:-3}"
readonly DEFAULT_FAULT_RATE="${TARANTINO_FAULT_RATE:-50}"
readonly DEFAULT_POLL_SECONDS="${TARANTINO_TRACE_POLL_SECONDS:-0.2}"
readonly DEFAULT_CASE_TIMEOUT_SECONDS="${TARANTINO_PHASE_TIMEOUT_SECONDS:-300}"
readonly DEFAULT_OPS_PORT="${TARANTINO_OPS_PORT:-8081}"
readonly DEFAULT_WORKER_PORT="${TARANTINO_WORKER_PORT:-7000}"
readonly BENCH_JAR="${TARANTINO_BENCH_JAR:-bench/target/bench-1.0-SNAPSHOT.jar}"
readonly RUNS_DIR="${TARANTINO_RUNS_DIR:-benchmarks/runs}"
readonly CLUSTER_DIR="${TARANTINO_CLUSTER_DIR:-cluster}"
readonly CHAOS_DIR="${TARANTINO_CHAOS_DIR:-scripts/chaos}"

resolve_public_port() {
    if [[ -n ${TARANTINO_PUBLIC_PORT:-} ]]; then
        printf '%s\n' "$TARANTINO_PUBLIC_PORT"
        return
    fi
    local port=""
    if [[ -f "$CLUSTER_DIR/resources.env" ]]; then
        port=$(awk -F= '$1 == "TARANTINO_PUBLIC_PORT" { print $2 }' "$CLUSTER_DIR/resources.env" | tr -d '\r' | tail -n 1)
    fi
    printf '%s\n' "${port:-80}"
}

readonly DEFAULT_PUBLIC_PORT="$(resolve_public_port)"

readonly WORKER_JOIN="n4-w1"
readonly WORKER_LEAVE="n3-w1"
readonly WORKER_ROLE_MOVE="n2-w1"
readonly ROLES_WITHOUT_QUERY='["crawler","indexer"]'
readonly ROLES_ALL='["crawler","indexer","query"]'

fault_load_pid=""
health_pid=""
trace_cases_staging=""
trace_cases_count=0

fail_usage() {
    echo "Usage: $0 <local|grid> [--dry-run]" >&2
    exit "$WRONG_USAGE"
}

fail() {
    echo "routing-trace error: $1" >&2
    exit 1
}

validate_positive_int() {
    local value=$1 label=$2
    if [[ ! $value =~ ^[1-9][0-9]*$ ]]; then
        echo "$label must be a positive integer, got: $value" >&2
        exit "$WRONG_USAGE"
    fi
}

utc_now() {
    local ts
    ts=$(date -u +"%Y-%m-%dT%H:%M:%S.%3NZ" 2>/dev/null || true)
    if [[ -z $ts || $ts == *N* ]]; then
        ts=$(date -u +"%Y-%m-%dT%H:%M:%SZ")
    fi
    printf '%s\n' "$ts"
}

json_escape() {
    local value=$1
    value=${value//\\/\\\\}
    value=${value//\"/\\\"}
    value=${value//$'\n'/\\n}
    value=${value//$'\r'/\\r}
    value=${value//$'\t'/\\t}
    printf '%s' "$value"
}

json_string_or_null() {
    local value=$1
    if [[ -z $value ]]; then
        printf 'null'
    else
        printf '"%s"' "$(json_escape "$value")"
    fi
}

validate_trace_case_args() {
    local kind=$1 repetition=$2 counted=$3 instance=$4 endpoint=$5 command_at=$6
    case $kind in
        join | leave | recover | role_move) ;;
        *) fail "invalid trace case kind: '$kind'" ;;
    esac
    if [[ ! $repetition =~ ^[1-9][0-9]*$ ]]; then
        fail "invalid trace case repetition: '$repetition'"
    fi
    if [[ $counted != true && $counted != false ]]; then
        fail "invalid trace case counted boolean: '$counted'"
    fi
    if [[ -z $instance || $instance =~ [[:space:]] ]]; then
        fail "invalid trace case instance: '$instance'"
    fi
    if [[ -n $endpoint && $endpoint =~ [[:space:]] ]]; then
        fail "invalid trace case endpoint: '$endpoint'"
    fi
    if [[ -z $command_at || $command_at != *Z ]]; then
        fail "invalid trace case command_at UTC timestamp: '$command_at'"
    fi
}

trace_cases_init() {
    local run_dir=$1
    mkdir -p "$run_dir"
    trace_cases_staging="$run_dir/.trace-cases.entries.tmp"
    : > "$trace_cases_staging"
    trace_cases_count=0
}

trace_cases_append() {
    local kind=$1
    local repetition=$2
    local counted=$3
    local instance=$4
    local endpoint=$5
    local command_at=$6
    local health_ok_at=$7
    local ready_ok_at=$8
    local rejoin_command_at=$9
    local window_end_at=${10}

    validate_trace_case_args "$kind" "$repetition" "$counted" "$instance" "$endpoint" "$command_at"

    local entry
    entry=$(printf '    {"kind":"%s","repetition":%s,"counted":%s,"instance":"%s","endpoint":%s,"command_at":"%s","health_ok_at":%s,"ready_ok_at":%s,"rejoin_command_at":%s,"window_end_at":%s}' \
        "$kind" \
        "$repetition" \
        "$counted" \
        "$(json_escape "$instance")" \
        "$(json_string_or_null "$endpoint")" \
        "$(json_escape "$command_at")" \
        "$(json_string_or_null "$health_ok_at")" \
        "$(json_string_or_null "$ready_ok_at")" \
        "$(json_string_or_null "$rejoin_command_at")" \
        "$(json_string_or_null "$window_end_at")")

    if (( trace_cases_count > 0 )); then
        printf ',\n' >> "$trace_cases_staging"
    fi
    printf '%s' "$entry" >> "$trace_cases_staging"
    trace_cases_count=$((trace_cases_count + 1))
}

trace_cases_finalize() {
    local output_file=$1
    local tmp_file="$output_file.tmp"
    if (( trace_cases_count == 0 )); then
        fail "refusing to write empty trace-cases.json"
    fi
    {
        printf '{\n  "cases": [\n'
        cat "$trace_cases_staging"
        printf '\n  ]\n}\n'
    } > "$tmp_file"
    mv "$tmp_file" "$output_file"
    rm -f "$trace_cases_staging"
    trace_cases_staging=""
}

state_hypotheses() {
    local design=$1
    echo "H1: join_propagation in local includes loading the whole index before /ready/query returns 200; in grid join_ready_seconds stays below 5 s because postings stay distributed across Hazelcast members"
    echo "H2: leave_propagation is bounded by Consul's TARANTINO_CHECK_SECONDS (2 s) + 1 s timeout + one consul-template render/reload; requests_failed_while_leaving stays near 0 with gateway retry enabled"
    echo "H3: recover_propagation matches join_propagation after start-process.sh n3 worker and routes traffic back to n3-w1 once passing"
    echo "H4: role_move on n2-w1 removes it from query_ready without stopping the worker process and restores it after reassigning query"
    if [[ $design == grid ]]; then
        echo "H5: in design grid, joining n4-w1 and leaving n3-w1 trigger Hazelcast partition migrations whose duration (migration_seconds) and impact on search p95 (migration_latency_p95 vs 30 s baseline) are recorded"
    fi
}

print_plan() {
    local design=$1 repetitions=$2 rep
    state_hypotheses "$design"
    echo "Deploy: design $design at W3 with TARANTINO_CANDIDATES=mirror (n4 runs no worker), wait until corpus is PUBLISHED"
    echo "Background load & health: open-loop load at ${DEFAULT_FAULT_RATE} req/s through gateway of n1, and bench health every 200 ms"
    echo "Repetitions: $repetitions (each runs the 4 counted cases in order, then uncounted n4 cleanup)"
    for (( rep = 1; rep <= repetitions; rep++ )); do
        echo "Repetition $rep / case 1 (join, counted=true, $WORKER_JOIN): start-process.sh n4 worker -> /health 200 -> role query ACTIVE -> /ready/query 200 -> Consul passing -> in query_ready -> first routed request"
        echo "Repetition $rep / case 2 (leave, counted=true, $WORKER_LEAVE): kill-process.sh n3 worker -> first retried/failed request -> Consul critical -> out of query_ready"
        echo "Repetition $rep / case 3 (recover, counted=true, $WORKER_LEAVE): start-process.sh n3 worker -> same events as case 1"
        echo "Repetition $rep / case 4 (role_move, counted=true, $WORKER_ROLE_MOVE): PUT /control/workers/$WORKER_ROLE_MOVE/roles $ROLES_WITHOUT_QUERY -> out of query_ready -> PUT $ROLES_ALL -> /ready/query 200 -> back in query_ready"
        echo "Repetition $rep / cleanup (leave, counted=false, $WORKER_JOIN): kill-process.sh n4 worker back to W3 (recorded, not counted)"
    done
    echo "Outputs: trace-cases.json, health.csv, routing.csv, trace.csv and summary.csv via bench trace <run dir>"
}

stop_background_pid() {
    local pid=$1 label=$2
    if [[ -n $pid ]] && kill -0 "$pid" 2>/dev/null; then
        kill -TERM "$pid" 2>/dev/null || true
        if ! wait "$pid" 2>/dev/null; then
            echo "warning: background $label (pid $pid) exited non-zero during stop" >&2
        fi
    fi
}

cleanup() {
    local exit_code=$?
    stop_background_pid "$fault_load_pid" "fault-load"
    stop_background_pid "$health_pid" "bench-health"
    fault_load_pid=""
    health_pid=""
    if [[ -n $trace_cases_staging && -f $trace_cases_staging ]]; then
        rm -f "$trace_cases_staging"
    fi
    return "$exit_code"
}

require_executable() {
    local path=$1
    [[ -x $path ]] || fail "required executable not found: $path"
}

node_host() {
    local node=$1
    local addr_var="TARANTINO_ADDRESS_${node}"
    local host="${!addr_var:-}"
    if [[ -n $host ]]; then
        printf '%s\n' "$host"
        return
    fi
    local legacy_var="TARANTINO_${node^^}_HOST"
    host="${!legacy_var:-}"
    if [[ -n $host ]]; then
        printf '%s\n' "$host"
        return
    fi
    if [[ -f "$CLUSTER_DIR/inventory.env" ]]; then
        host=$(awk -F= -v k="TARANTINO_ADDRESS_${node}" '$1 == k { print $2 }' "$CLUSTER_DIR/inventory.env" | tr -d '\r' | tail -n 1)
    fi
    [[ -n $host ]] || fail "cannot resolve host for $node (set $addr_var or provide $CLUSTER_DIR/inventory.env)"
    printf '%s\n' "$host"
}

wait_http_200() {
    local url=$1 timeout_s=$2 deadline status
    deadline=$(( $(date +%s) + timeout_s ))
    while (( $(date +%s) <= deadline )); do
        status=$(curl -s -o /dev/null -w '%{http_code}' --max-time 2 "$url" || true)
        if [[ $status == 200 ]]; then
            utc_now
            return 0
        fi
        sleep "$DEFAULT_POLL_SECONDS"
    done
    return 1
}

wait_http_not_200() {
    local url=$1 timeout_s=$2 deadline status
    deadline=$(( $(date +%s) + timeout_s ))
    while (( $(date +%s) <= deadline )); do
        status=$(curl -s -o /dev/null -w '%{http_code}' --max-time 2 "$url" || true)
        if [[ $status != 200 ]]; then
            return 0
        fi
        sleep "$DEFAULT_POLL_SECONDS"
    done
    return 1
}

wait_cluster_ready() {
    local design=$1 ops_url=$2 timeout_s=$3
    if [[ -n ${TARANTINO_WAIT_READY_CMD:-} ]]; then
        "$TARANTINO_WAIT_READY_CMD" "$design" "$ops_url" "$timeout_s"
        return $?
    fi
    local deadline body
    deadline=$(( $(date +%s) + timeout_s ))
    while (( $(date +%s) <= deadline )); do
        body=$(curl -fsS --max-time 3 "$ops_url/control/status" 2>/dev/null || true)
        if [[ -n $body ]]; then
            if [[ $design != grid || $body != *'"cluster_safe":false'* ]]; then
                return 0
            fi
        fi
        sleep "$DEFAULT_POLL_SECONDS"
    done
    fail "cluster did not become ready within ${timeout_s}s at $ops_url"
}

assign_worker_roles() {
    local ops_url=$1 worker_id=$2 roles_json=$3
    curl -fsS -X PUT \
        -H "Content-Type: application/json" \
        -d "$roles_json" \
        "$ops_url/control/workers/$worker_id/roles" > /dev/null
}

start_background_tools() {
    local run_dir=$1 gateway_url=$2
    if [[ -n ${TARANTINO_FAULT_LOAD_CMD:-} ]]; then
        "$TARANTINO_FAULT_LOAD_CMD" "$run_dir" "$gateway_url" &
        fault_load_pid=$!
    else
        fail "TARANTINO_FAULT_LOAD_CMD is not configured (bench fault-load CLI contract pending confirmation)"
    fi
    if [[ -n ${TARANTINO_HEALTH_CMD:-} ]]; then
        "$TARANTINO_HEALTH_CMD" "$run_dir" &
        health_pid=$!
    else
        fail "TARANTINO_HEALTH_CMD is not configured (bench health CLI contract pending confirmation)"
    fi
}

run_bench_trace() {
    local run_dir=$1
    if [[ -n ${TARANTINO_TRACE_CMD:-} ]]; then
        "$TARANTINO_TRACE_CMD" "$run_dir"
    else
        java -jar "$BENCH_JAR" trace "$run_dir"
    fi
}

format_endpoint() {
    local host=$1 port=$2
    if [[ $host == *:* && $host != \[*\] ]]; then
        printf '[%s]:%s\n' "$host" "$port"
    else
        printf '%s:%s\n' "$host" "$port"
    fi
}

run_case_join_or_recover() {
    local kind=$1 rep=$2 node=$3 worker_id=$4 design=$5 ops_url=$6
    local worker_host worker_url endpoint command_at health_ok_at ready_ok_at window_end_at
    worker_host=$(node_host "$node")
    endpoint=$(format_endpoint "$worker_host" "$DEFAULT_WORKER_PORT")
    worker_url="http://$endpoint"

    wait_cluster_ready "$design" "$ops_url" "$DEFAULT_CASE_TIMEOUT_SECONDS"
    command_at=$(utc_now)
    "$CHAOS_DIR/start-process.sh" "$node" worker
    health_ok_at=$(wait_http_200 "$worker_url/health" "$DEFAULT_CASE_TIMEOUT_SECONDS" || true)
    ready_ok_at=$(wait_http_200 "$worker_url/ready/query" "$DEFAULT_CASE_TIMEOUT_SECONDS" || true)
    wait_cluster_ready "$design" "$ops_url" "$DEFAULT_CASE_TIMEOUT_SECONDS"
    window_end_at=$(utc_now)

    trace_cases_append "$kind" "$rep" true "$worker_id" "$endpoint" \
        "$command_at" "$health_ok_at" "$ready_ok_at" "" "$window_end_at"
}

run_case_leave() {
    local rep=$1 counted=$2 node=$3 worker_id=$4 design=$5 ops_url=$6
    local worker_host worker_url endpoint command_at window_end_at
    worker_host=$(node_host "$node")
    endpoint=$(format_endpoint "$worker_host" "$DEFAULT_WORKER_PORT")
    worker_url="http://$endpoint"

    wait_cluster_ready "$design" "$ops_url" "$DEFAULT_CASE_TIMEOUT_SECONDS"
    command_at=$(utc_now)
    "$CHAOS_DIR/kill-process.sh" "$node" worker
    wait_http_not_200 "$worker_url/ready/query" "$DEFAULT_CASE_TIMEOUT_SECONDS" || true
    wait_cluster_ready "$design" "$ops_url" "$DEFAULT_CASE_TIMEOUT_SECONDS"
    window_end_at=$(utc_now)

    trace_cases_append leave "$rep" "$counted" "$worker_id" "$endpoint" \
        "$command_at" "" "" "" "$window_end_at"
}

run_case_role_move() {
    local rep=$1 node=$2 worker_id=$3 design=$4 ops_url=$5
    local worker_host worker_url endpoint command_at rejoin_command_at ready_ok_at window_end_at
    worker_host=$(node_host "$node")
    endpoint=$(format_endpoint "$worker_host" "$DEFAULT_WORKER_PORT")
    worker_url="http://$endpoint"

    wait_cluster_ready "$design" "$ops_url" "$DEFAULT_CASE_TIMEOUT_SECONDS"
    command_at=$(utc_now)
    assign_worker_roles "$ops_url" "$worker_id" "$ROLES_WITHOUT_QUERY"
    wait_http_not_200 "$worker_url/ready/query" "$DEFAULT_CASE_TIMEOUT_SECONDS" || true
    rejoin_command_at=$(utc_now)
    assign_worker_roles "$ops_url" "$worker_id" "$ROLES_ALL"
    ready_ok_at=$(wait_http_200 "$worker_url/ready/query" "$DEFAULT_CASE_TIMEOUT_SECONDS" || true)
    wait_cluster_ready "$design" "$ops_url" "$DEFAULT_CASE_TIMEOUT_SECONDS"
    window_end_at=$(utc_now)

    trace_cases_append role_move "$rep" true "$worker_id" "$endpoint" \
        "$command_at" "" "$ready_ok_at" "$rejoin_command_at" "$window_end_at"
}

run_live() {
    local design=$1 repetitions=$2
    require_executable "$CLUSTER_DIR/teardown.sh"
    require_executable "$CLUSTER_DIR/deploy.sh"
    require_executable "$CHAOS_DIR/start-process.sh"
    require_executable "$CHAOS_DIR/kill-process.sh"
    require_executable "$CLUSTER_DIR/collect.sh"

    local n1_host gateway_url ops_url run_id run_dir rep
    n1_host=$(node_host n1)
    gateway_url="http://$n1_host:$DEFAULT_PUBLIC_PORT"
    ops_url="http://$n1_host:$DEFAULT_OPS_PORT"

    run_id="${TARANTINO_RUN_ID:-$(date -u +%Y%m%d-%H%M%S)-routing-trace-${design}}"
    run_dir="$RUNS_DIR/$run_id"
    mkdir -p "$run_dir"
    trap cleanup EXIT

    state_hypotheses "$design"
    "$CLUSTER_DIR/teardown.sh"
    TARANTINO_CANDIDATES=mirror "$CLUSTER_DIR/deploy.sh" "$design" W3
    wait_cluster_ready "$design" "$ops_url" "$DEFAULT_CASE_TIMEOUT_SECONDS"

    trace_cases_init "$run_dir"
    start_background_tools "$run_dir" "$gateway_url"

    for (( rep = 1; rep <= repetitions; rep++ )); do
        run_case_join_or_recover join "$rep" n4 "$WORKER_JOIN" "$design" "$ops_url"
        run_case_leave "$rep" true n3 "$WORKER_LEAVE" "$design" "$ops_url"
        run_case_join_or_recover recover "$rep" n3 "$WORKER_LEAVE" "$design" "$ops_url"
        run_case_role_move "$rep" n2 "$WORKER_ROLE_MOVE" "$design" "$ops_url"
        run_case_leave "$rep" false n4 "$WORKER_JOIN" "$design" "$ops_url"
    done

    trace_cases_finalize "$run_dir/trace-cases.json"
    stop_background_pid "$fault_load_pid" "fault-load"
    stop_background_pid "$health_pid" "bench-health"
    fault_load_pid=""
    health_pid=""

    "$CLUSTER_DIR/collect.sh" "$run_dir"
    run_bench_trace "$run_dir"
}

main() {
    validate_positive_int "$DEFAULT_REPETITIONS" "TARANTINO_REPETITIONS"
    validate_positive_int "$DEFAULT_FAULT_RATE" "TARANTINO_FAULT_RATE"

    if (( $# < 1 || $# > 2 )); then
        fail_usage
    fi
    local design=$1 dry_run=false
    case $design in
        local | grid) ;;
        *) fail_usage ;;
    esac
    if (( $# == 2 )); then
        if [[ $2 != --dry-run ]]; then
            fail_usage
        fi
        dry_run=true
    fi

    if $dry_run; then
        print_plan "$design" "$DEFAULT_REPETITIONS"
    else
        run_live "$design" "$DEFAULT_REPETITIONS"
    fi
}

if [[ ${BASH_SOURCE[0]} == "$0" ]]; then
    main "$@"
fi
