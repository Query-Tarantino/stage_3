#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."

readonly WRONG_USAGE=2
readonly EXPERIMENT=local-comparison
readonly REPETITIONS="${TARANTINO_REPETITIONS:-3}"
readonly CLIENTS_LIST="${TARANTINO_CLIENTS_LIST:-8 32 64}"
readonly PHASE_TIMEOUT_SECONDS="${TARANTINO_PHASE_TIMEOUT_SECONDS:-1800}"
readonly KNOWN_DESIGNS="local grid"
readonly KNOWN_PROCESSES="1 2 3 4"
readonly RUNS_DIR=benchmarks/runs
readonly MIRROR=benchmarks/mirror
readonly CORPUS_SHA=workload/corpus.sha256
readonly CORPUS_QUERIES=workload/expected/corpus-queries.json
readonly BENCH_JAR=bench/target/bench-1.0-SNAPSHOT.jar
readonly PUBLIC_URL=http://gateway
readonly OPERATIONAL_URL=http://gateway:8081
readonly NODE=local
readonly PROJECT=tarantino-local
readonly COMPOSE_FILE=docker-compose.dev.yml
readonly COMPOSE=(docker compose -f "$COMPOSE_FILE")
export COMPOSE_FILE COMPOSE_PROJECT_NAME=$PROJECT
read -r -a DESIGNS <<< "${TARANTINO_DESIGNS:-$KNOWN_DESIGNS}"
read -r -a PROCESSES <<< "${TARANTINO_LOCAL_PROCESSES:-$KNOWN_PROCESSES}"

dry_run=false
only_repetition=""
stats_pid=""

fail_usage() {
    echo "Usage: $0 [--repetition <n>] [--dry-run]: the designs compared on this computer, with 1 to 4 worker processes (SPEC 9)" >&2
    exit "$WRONG_USAGE"
}

fail() {
    echo "local-comparison: $1" >&2
    exit 1
}

instant() {
    date -u +%Y-%m-%dT%H:%M:%SZ
}

read_flags() {
    while (( $# > 0 )); do
        case $1 in
            --dry-run) dry_run=true ;;
            --repetition)
                (( $# >= 2 )) && [[ $2 =~ ^[1-9][0-9]*$ ]] && (( $2 <= REPETITIONS )) || fail_usage
                only_repetition=$2
                shift
                ;;
            *) fail_usage ;;
        esac
        shift
    done
    [[ $REPETITIONS =~ ^[1-9][0-9]*$ ]] || fail_usage
    local value
    for value in "${DESIGNS[@]}"; do [[ " $KNOWN_DESIGNS " == *" $value "* ]] || fail_usage; done
    for value in "${PROCESSES[@]}"; do [[ " $KNOWN_PROCESSES " == *" $value "* ]] || fail_usage; done
}

repetitions() {
    if [[ -n $only_repetition ]]; then
        echo "$only_repetition"
    else
        seq 1 "$REPETITIONS"
    fi
}

trials_of() {
    local repetition=$1 processes design
    for processes in "${PROCESSES[@]}"; do
        for design in "${DESIGNS[@]}"; do
            echo "design-$design-config-P$processes-rep-$repetition $design $processes"
        done
    done
}

corpus_books() {
    grep -c '[0-9]' "$CORPUS_SHA"
}

state_hypotheses() {
    echo "Single host: every process of the stack, the load generator included, shares this computer's CPUs, memory and disk; P<n> is n worker processes on it, so every scaling is of processes, never of machines"
    echo "Local H1: P1 local indexes 10 to 30 books/s and P1 grid at least twice that, because grid's postings go to the worker's own member and MongoDB only gets the batch document"
    echo "Local H2: from P1 to P4, local indexing grows by x1.2 to 1.8 and grid by x1.3 to 2.0: the extra processes share the same cores and the same MongoDB"
    echo "Local H3: at P1 grid and local answer with the same search p95 within 20 %; from P2 on grid's p95 is higher, by its term tasks to other members, which here cross loopback instead of the network"
    echo "Local H4: process_memory of each worker stays flat in local, the whole index in every instance, and falls in grid with each process added, the index split among the members"
}

print_plan() {
    local repetition trial design processes
    state_hypotheses
    echo "Corpus: the $(corpus_books) books of $MIRROR; search phases of $CLIENTS_LIST clients through the gateway of the stack"
    for repetition in $(repetitions); do
        while read -r trial design processes; do
            echo "Trial $trial: design $design with $processes worker processes on this computer"
        done < <(trials_of "$repetition")
    done
}

require_inputs() {
    local others
    [[ -f $BENCH_JAR ]] || fail "$BENCH_JAR is missing: mvn -DskipTests package first"
    [[ -f $CORPUS_QUERIES ]] || fail "$CORPUS_QUERIES is missing"
    command -v java > /dev/null || fail "java is missing: bench stats and bench manifest run on this computer, where docker is"
    others=$(docker ps --format '{{.Names}}' | grep -v "^$PROJECT-" | tr '\n' ' ' || true)
    [[ -z ${others// /} ]] || fail "other containers run on this computer, $others: bench stats would count them as processes of the stack"
}

check_corpus() {
    "${COMPOSE[@]}" run --rm -T --no-deps --entrypoint sh bench cluster/corpus/check-mirror.sh "$MIRROR" "$CORPUS_SHA" < /dev/null \
        || fail "$MIRROR does not match $CORPUS_SHA"
}

in_stack() {
    "${COMPOSE[@]}" run --rm -T --no-deps -e "TARANTINO_PUBLIC_URL=$PUBLIC_URL" -e "TARANTINO_OPERATIONAL_URL=$OPERATIONAL_URL" "$@" < /dev/null
}

bench() {
    in_stack bench "$@"
}

bench_here() {
    java -jar "$BENCH_JAR" "$@" < /dev/null
}

start_stats() {
    mkdir -p "$1/nodes/$NODE"
    bench_here stats "$1/nodes/$NODE" > /dev/null 2>&1 &
    stats_pid=$!
}

stop_stats() {
    if [[ -n $stats_pid ]] && kill -0 "$stats_pid" 2> /dev/null; then
        kill -TERM "$stats_pid" 2> /dev/null || true
        wait "$stats_pid" 2> /dev/null || true
    fi
    stats_pid=""
}

deploy() {
    local design=$1 processes=$2
    "${COMPOSE[@]}" --profile tools down -v < /dev/null > /dev/null 2>&1 || true
    export TARANTINO_INDEX_DESIGN=$design TARANTINO_CANDIDATES=mirror
    "${COMPOSE[@]}" up -d --no-build --wait --wait-timeout 300 --scale "worker=$processes" < /dev/null
}

collect_logs() {
    local run_dir=$1 trial=$2 service
    mkdir -p "$run_dir/logs/$trial/$NODE"
    for service in worker control gateway; do
        "${COMPOSE[@]}" logs --no-color --timestamps "$service" < /dev/null > "$run_dir/logs/$trial/$NODE/$service.log" 2>&1 || true
    done
}

measure_trial() {
    local run_dir=$1 trial=$2 clients
    echo "Step 2 at $(instant): waiting for the $(corpus_books) books to be PUBLISHED"
    bench wait PUBLISHED "$(corpus_books)" "$PHASE_TIMEOUT_SECONDS" || { echo "Trial $trial: the corpus was not published"; return 1; }
    echo "Step 3 at $(instant): every instance ready on one index version, and in grid a safe cluster"
    bench ready "$OPERATIONAL_URL" "$PHASE_TIMEOUT_SECONDS" || { echo "Trial $trial: not ready"; return 1; }
    echo "Step 4 at $(instant): checks equivalence on every instance and the gateway"
    mkdir -p "$run_dir/equivalence"
    in_stack checks equivalence "$CORPUS_QUERIES" --output "$run_dir/equivalence/$trial.json" \
        || { echo "Trial $trial: checks equivalence failed, so nothing is timed"; return 1; }
    for clients in $CLIENTS_LIST; do
        echo "Step 5 at $(instant): $clients clients on $PUBLIC_URL"
        bench load "$PUBLIC_URL" "$run_dir" "$clients" "$trial-clients-$clients" || { echo "Trial $trial: the phase of $clients clients failed"; return 1; }
    done
    bench search-latency "$run_dir" "$trial" || echo "Trial $trial: bench search-latency has no measures"
}

run_trial() {
    local run_dir=$1 trial=$2 design=$3 processes=$4 outcome=0
    echo "=== Trial $trial: design $design with $processes worker processes at $(instant) ==="
    echo "Step 1 at $(instant): a fresh stack"
    if deploy "$design" "$processes"; then
        measure_trial "$run_dir" "$trial" || outcome=1
    else
        echo "Trial $trial: the stack did not start, so it measures nothing"
        outcome=1
    fi
    echo "Step 6 at $(instant): the logs are collected, the indexing measured and the trial recorded"
    collect_logs "$run_dir" "$trial"
    bench indexing "$run_dir" "$trial" || { echo "Trial $trial: bench indexing has no measures"; outcome=1; }
    bench_here manifest trial "$run_dir" "$trial" || echo "Trial $trial: bench manifest trial failed"
    return "$outcome"
}

finish_run() {
    local run_dir=$1 repetition=$2 trial design processes
    stop_stats
    [[ -f $run_dir/nodes/$NODE/host.csv ]] && mv "$run_dir/nodes/$NODE/host.csv" "$run_dir/host.csv"
    while read -r trial design processes; do
        bench usage "$run_dir" "$trial" || echo "Trial $trial: bench usage has no measures"
    done < <(trials_of "$repetition")
    bench_here manifest finish "$run_dir" || echo "bench manifest finish failed"
    "${COMPOSE[@]}" --profile tools down -v < /dev/null > /dev/null 2>&1 || true
}

measure_repetition() {
    local repetition=$1 run_id run_dir failed=0 trial design processes
    run_id=$(bench_here manifest start "$RUNS_DIR" "$EXPERIMENT" 0 -- "$0" --repetition "$repetition" | tr -d '\r' | tail -n 1) \
        || fail "bench manifest start failed"
    run_dir=$RUNS_DIR/$run_id
    echo "Opened run $run_id: repetition $repetition of $REPETITIONS"
    trap stop_stats EXIT
    start_stats "$run_dir"
    {
        state_hypotheses
        while read -r trial design processes; do
            run_trial "$run_dir" "$trial" "$design" "$processes" || failed=$((failed + 1))
        done < <(trials_of "$repetition")
        echo "Done at $(instant): $failed trials failed"
    } 2>&1 | tee -a "$run_dir/log.txt"
    finish_run "$run_dir" "$repetition" 2>&1 | tee -a "$run_dir/log.txt"
}

main() {
    read_flags "$@"
    if $dry_run; then
        print_plan
        return 0
    fi
    require_inputs
    "${COMPOSE[@]}" --profile tools build < /dev/null
    check_corpus
    local repetition
    for repetition in $(repetitions); do
        measure_repetition "$repetition"
    done
    echo "Then compare every repetition: java -jar $BENCH_JAR comparison $RUNS_DIR/<run of each repetition>..."
}

main "$@"
