#!/usr/bin/env bash
set -euo pipefail

SCRIPT_COMMAND=("$0" "$@")
readonly SCRIPT_COMMAND
SCRIPT_NUMBER=$(basename "$0" | cut -c1-2)
readonly SCRIPT_NUMBER

cd "$(dirname "${BASH_SOURCE[0]}")/../.."

readonly BENCH_JAR=bench/target/bench-1.0-SNAPSHOT.jar
readonly RUNS_DIR=benchmarks/runs
readonly WORKERS=3
readonly CONTROLS=2
readonly CRASH_EXIT_CODE=1
readonly CRASH_EXIT_TIMEOUT_SECONDS=120
readonly PAUSE_LONGER_THAN_LEASE_SECONDS=10
readonly WRONG_USAGE=2
readonly EVERY_PROFILE="*"
readonly DESIGNS=(local grid)
readonly DEFAULT_TAKE=transactional
readonly BENCH_ENVIRONMENT=(-e TARANTINO_PUBLIC_URL=http://worker:7000 -e TARANTINO_OPERATIONAL_URL=http://control:7004 -e TARANTINO_WORKLOAD=workload)

COMPOSE=(docker compose -f docker-compose.dev.yml --env-file scripts/recovery/recovery.env)
mapfile -t SERVICES < <("${COMPOSE[@]}" config --services)
readonly COMPOSE SERVICES

run_dir=""
run_dir_file=""
failed_at=""

run_recovery() {
    require_design
    local log exit_code
    log=$(mktemp)
    run_dir_file=$(mktemp)
    set +e
    (set -e; recovery_run "$@") 2>&1 | tee "$log"
    exit_code=${PIPESTATUS[0]}
    set -e
    keep_log "$log"
    exit "$exit_code"
}

require_design() {
    export TARANTINO_INDEX_DESIGN=${TARANTINO_INDEX_DESIGN:-${DESIGNS[0]}}
    local design
    for design in "${DESIGNS[@]}"; do
        [[ $TARANTINO_INDEX_DESIGN == "$design" ]] && return 0
    done
    echo "Usage: [TARANTINO_INDEX_DESIGN=<${DESIGNS[*]// /|}>] ${SCRIPT_COMMAND[0]}" >&2
    exit "$WRONG_USAGE"
}

recovery_run() {
    trap close_run EXIT
    build_bench
    "$@"
}

build_bench() {
    "${COMPOSE[@]}" build bench
}

seed_mirror() {
    export TARANTINO_CANDIDATES=mirror
}

start_stack() {
    "${COMPOSE[@]}" --profile "$EVERY_PROFILE" down -v
    "${COMPOSE[@]}" up -d --build --scale "worker=$WORKERS" --scale "control=$CONTROLS"
}

start_stack_with_one_armed_worker() {
    local point=$1
    "${COMPOSE[@]}" --profile "$EVERY_PROFILE" down -v
    TARANTINO_CRASH_AT=$point "${COMPOSE[@]}" up -d --build --scale worker=1 --scale "control=$CONTROLS"
    await_armed_worker "$(first_worker)"
    start_missing_workers
}

await_armed_worker() {
    local armed=$1 deadline=$((SECONDS + CRASH_EXIT_TIMEOUT_SECONDS)) health
    while (( SECONDS < deadline )); do
        health=$(container_field "$armed" '{{.State.Health.Status}} {{.State.Status}}')
        if [[ $health == healthy* || $health == *exited ]]; then
            return
        fi
        sleep 1
    done
    echo "The armed worker was neither healthy nor stopped within $CRASH_EXIT_TIMEOUT_SECONDS s" >&2
    return 1
}

start_missing_workers() {
    "${COMPOSE[@]}" up -d --no-recreate --scale "worker=$WORKERS" --scale "control=$CONTROLS"
}

run_experiment() {
    echo "recovery-$SCRIPT_NUMBER-$TARANTINO_INDEX_DESIGN-${TARANTINO_QUEUE_TAKE:-$DEFAULT_TAKE}-r$WORKERS"
}

open_run() {
    local run_id
    run_id=$(java -jar "$BENCH_JAR" manifest start "$RUNS_DIR" "$(run_experiment)" 0 -- "${SCRIPT_COMMAND[@]}")
    run_dir="$RUNS_DIR/$run_id"
    mkdir -p "$run_dir/logs"
    echo "$run_dir" > "$run_dir_file"
    echo "Opened run $run_id with failed_at $failed_at"
}

recover_from_crash() {
    local point=$1 crashed
    start_stack_with_one_armed_worker "$point"
    crashed=$(await_crash)
    failed_at=${crashed#* }
    open_run
    bring_back "${crashed%% *}"
    recover
}

recover_from_pause() {
    local state_in_flight=$1 paused
    seed_mirror
    start_stack
    bench wait "$state_in_flight"
    paused=$(first_worker)
    failed_at=$(utc_now)
    docker pause "$paused"
    sleep "$PAUSE_LONGER_THAN_LEASE_SECONDS"
    docker unpause "$paused"
    open_run
    recover
}

await_crash() {
    local deadline=$((SECONDS + CRASH_EXIT_TIMEOUT_SECONDS)) crashed
    while (( SECONDS < deadline )); do
        crashed=$(first_crash)
        if [[ -n $crashed ]]; then
            echo "$crashed"
            return
        fi
        sleep 1
    done
    echo "No worker exited with code $CRASH_EXIT_CODE within $CRASH_EXIT_TIMEOUT_SECONDS s" >&2
    return 1
}

first_crash() {
    "${COMPOSE[@]}" ps --all --quiet worker \
        | xargs docker inspect --format '{{.State.Status}} {{.State.ExitCode}} {{.Id}} {{.State.FinishedAt}}' \
        | awk -v code="$CRASH_EXIT_CODE" '$1 == "exited" && $2 == code { print $3, $4; exit }'
}

first_worker() {
    "${COMPOSE[@]}" ps --quiet worker | head -1
}

bring_back() {
    local crashed=$1
    docker logs --timestamps "$crashed" > "$run_dir/logs/worker-crashed.log" 2>&1
    restart_on_its_node "$crashed"
    start_missing_workers
}

restart_on_its_node() {
    local crashed=$1 name environment labels
    name=$(container_field "$crashed" .Name)
    name=${name#/}
    environment=$(mktemp)
    labels=$(mktemp)
    container_field "$crashed" '{{range .Config.Env}}{{println .}}{{end}}' \
        | sed 's/^TARANTINO_CRASH_AT=.*/TARANTINO_CRASH_AT=/' > "$environment"
    container_field "$crashed" '{{range $key, $value := .Config.Labels}}{{$key}}={{$value}}{{println}}{{end}}' \
        | grep '^com\.docker\.compose\.' > "$labels"
    docker rename "$crashed" "$name-crashed"
    docker run --detach --name "$name" --hostname "$(container_field "$crashed" .Config.Hostname)" \
        --network "$(container_field "$crashed" '{{range $network, $_ := .NetworkSettings.Networks}}{{$network}}{{end}}')" \
        --network-alias worker --volumes-from "$crashed" --env-file "$environment" --label-file "$labels" \
        "$(container_field "$crashed" .Config.Image)" > /dev/null
    docker rm "$crashed" > /dev/null
    rm -f "$environment" "$labels"
}

container_field() {
    local container=$1 field=$2
    [[ $field == '{{'* ]] || field="{{$field}}"
    docker inspect --format "$field" "$container"
}

utc_in() {
    java -jar "$BENCH_JAR" instant "$1"
}

utc_now() {
    java -jar "$BENCH_JAR" instant
}

bench() {
    "${COMPOSE[@]}" run --rm -T "${BENCH_ENVIRONMENT[@]}" bench "$@" < /dev/null
}

recover() {
    bench recovery "$SCRIPT_NUMBER" "$(basename "$run_dir")" "$failed_at"
}

close_run() {
    if [[ -z $run_dir ]]; then
        return
    fi
    local service
    for service in "${SERVICES[@]}"; do
        "${COMPOSE[@]}" logs --no-color --timestamps "$service" > "$run_dir/logs/$service.log"
    done
    java -jar "$BENCH_JAR" manifest finish "$run_dir"
}

keep_log() {
    local log=$1 opened_run
    opened_run=$(cat "$run_dir_file")
    rm -f "$run_dir_file"
    if [[ -z $opened_run ]]; then
        echo "No run was opened; the output is in $log" >&2
        return
    fi
    mv "$log" "$opened_run/log.txt"
}
