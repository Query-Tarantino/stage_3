#!/usr/bin/env bash

readonly WRONG_USAGE=2
readonly REPETITIONS="${TARANTINO_REPETITIONS:-3}"
readonly KNOWN_DESIGNS=(local grid)
readonly CLIENTS_LIST="${TARANTINO_CLIENTS_LIST:-8 32 64}"
readonly PHASE_TIMEOUT_SECONDS="${TARANTINO_PHASE_TIMEOUT_SECONDS:-1800}"
readonly RUNS_DIR=benchmarks/runs
readonly BENCH=cluster/bench.sh
readonly CHECKS=cluster/checks.sh
readonly INVENTORY=cluster/inventory.env
readonly RESOURCES=cluster/resources.env
readonly CORPUS_SHA=workload/corpus.sha256
readonly CORPUS_QUERIES=workload/expected/corpus-queries.json
readonly OPERATIONAL_PORT=8081
readonly DEFAULT_PUBLIC_PORT=80
readonly LOAD_GATEWAYS=(n1 n2)
readonly WITH_SEARCH=search
readonly WITHOUT_SEARCH=none
readonly CLUSTER_SCRIPTS=(cluster/teardown.sh cluster/deploy.sh cluster/collect.sh cluster/sync-mirror.sh "$CHECKS" "$BENCH")

dry_run=false
only_repetition=""
record_pid=""

fail_usage() {
    echo "Usage: $0 [--dry-run] [--repetition <1 to $REPETITIONS>]" >&2
    exit "$WRONG_USAGE"
}

fail() {
    echo "$(basename "$0" .sh): $1" >&2
    exit 1
}

read_block_flags() {
    if [[ ! $REPETITIONS =~ ^[1-9][0-9]*$ ]]; then
        echo "TARANTINO_REPETITIONS must be a positive integer, not $REPETITIONS" >&2
        exit "$WRONG_USAGE"
    fi
    while (( $# > 0 )); do
        case $1 in
            --dry-run) dry_run=true ;;
            --repetition)
                if (( $# < 2 )) || ! is_repetition "$2"; then
                    fail_usage
                fi
                only_repetition=$2
                shift
                ;;
            *) fail_usage ;;
        esac
        shift
    done
}

is_repetition() {
    [[ $1 =~ ^[1-9][0-9]*$ ]] && (( $1 <= REPETITIONS ))
}

repetitions() {
    local repetition
    if [[ -n $only_repetition ]]; then
        echo "$only_repetition"
    else
        for (( repetition = 1; repetition <= REPETITIONS; repetition++ )); do
            echo "$repetition"
        done
    fi
}

require_one_of() {
    if (( $# < 3 )); then
        echo "No $1 given" >&2
        exit "$WRONG_USAGE"
    fi
    local label=$1 known=$2 value
    shift 2
    for value in "$@"; do
        [[ " $known " == *" $value "* ]] || { echo "Unknown $label $value, expected one of $known" >&2; exit "$WRONG_USAGE"; }
    done
    if (( $(printf '%s\n' "$@" | sort -u | wc -l) != $# )); then
        echo "Repeated $label in $*" >&2
        exit "$WRONG_USAGE"
    fi
}

require_designs() {
    require_one_of design "${KNOWN_DESIGNS[*]}" "$@"
}

describe_trial() {
    local trial=$1 design=$2 configuration=$3 phases=$4
    shift 4
    local description="$trial: design $design at $configuration"
    (( $# == 0 )) || description+=" with $*"
    [[ $phases == "$WITH_SEARCH" ]] || description+=", without search phases"
    echo "$description"
}

print_plan() {
    local fields number=0
    state_hypotheses
    if trials | grep -q " $WITH_SEARCH\b"; then
        echo "Search phases: $CLIENTS_LIST clients, half on the gateway of n1 and half on that of n2"
    fi
    while read -r -a fields; do
        number=$((number + 1))
        echo "Trial $number: $(describe_trial "${fields[@]}")"
    done < <(trials)
}

run_block() {
    local experiment=$1
    shift
    if $dry_run; then
        print_plan
        return 0
    fi
    measure "$experiment" "$@"
}

require_inputs() {
    local script file
    for script in "${CLUSTER_SCRIPTS[@]}"; do
        [[ -x $script ]] || fail "$script is missing or not executable"
    done
    for file in "$INVENTORY" "$CORPUS_SHA" "$CORPUS_QUERIES"; do
        [[ -f $file ]] || fail "$file is missing"
    done
    node_address n1 > /dev/null || fail "$INVENTORY gives no TARANTINO_ADDRESS_n1"
    node_address n2 > /dev/null || fail "$INVENTORY gives no TARANTINO_ADDRESS_n2"
    cluster/sync-mirror.sh --check < /dev/null || fail "the mirror of some node does not match $CORPUS_SHA"
}

node_address() {
    local address
    address=$(sed -n "s/^TARANTINO_ADDRESS_$1=//p" "$INVENTORY" | tail -n 1 | tr -d "\"'\r")
    [[ -n $address ]] && echo "$address"
}

operational_gateway() {
    echo "http://$(node_address n1):$OPERATIONAL_PORT"
}

public_gateways() {
    local node port="" urls=()
    if [[ -f $RESOURCES ]]; then
        port=$(sed -n 's/^TARANTINO_PUBLIC_PORT=//p' "$RESOURCES" | tail -n 1 | tr -d '"\r')
    fi
    for node in "${LOAD_GATEWAYS[@]}"; do
        urls+=("http://$(node_address "$node"):${port:-$DEFAULT_PUBLIC_PORT}")
    done
    local IFS=,
    echo "${urls[*]}"
}

corpus_books() {
    grep -c '[0-9]' "$CORPUS_SHA"
}

instant() {
    date -u +%Y-%m-%dT%H:%M:%SZ
}

measure() {
    local experiment=$1 run_id run_dir
    shift
    require_inputs
    run_id=$("$BENCH" manifest start "$RUNS_DIR" "$experiment" 0 -- "$0" "$@" < /dev/null | tr -d '\r' | tail -n 1) \
        || fail "bench manifest start failed"
    run_dir=$RUNS_DIR/$run_id
    [[ -d $run_dir ]] || fail "bench manifest start did not open $run_dir"
    run_trials "$run_dir" 2>&1 | tee -a "$run_dir/log.txt"
    return "${PIPESTATUS[0]}"
}

run_trials() {
    local run_dir=$1 fields failed=0
    trap stop_record EXIT
    print_plan
    echo "Corpus: cluster/sync-mirror.sh --check found every node's mirror matching $CORPUS_SHA before the first trial"
    while read -r -a fields; do
        run_trial "$run_dir" "${fields[@]}" < /dev/null || failed=$((failed + 1))
    done < <(trials)
    echo "Run summaries at $(instant): ingestion and coordination of every trial"
    "$BENCH" ingest-throughput "$run_dir" < /dev/null || { echo "bench ingest-throughput has no measures"; failed=$((failed + 1)); }
    "$BENCH" coordination "$run_dir" < /dev/null || { echo "bench coordination wrote nothing"; failed=$((failed + 1)); }
    "$BENCH" manifest finish "$run_dir" < /dev/null || echo "bench manifest finish failed" >&2
    echo "Done at $(instant): $failed trials failed"
    (( failed == 0 ))
}

run_trial() {
    local run_dir=$1 trial=$2 design=$3 configuration=$4 phases=$5 outcome=0 deployed=false
    shift 5
    echo "=== Trial $(describe_trial "$trial" "$design" "$configuration" "$phases" "$@") at $(instant) ==="
    echo "Step 1 at $(instant): a fresh deployment, bench record and the empty placement"
    if ! cluster/teardown.sh || ! env TARANTINO_CANDIDATES=mirror "$@" cluster/deploy.sh "$design" "$configuration"; then
        echo "Trial $trial: the deployment failed, so it measures nothing"
        outcome=1
    else
        deployed=true
        start_record "$run_dir"
        "$BENCH" placement "$run_dir" empty "$trial" || echo "Trial $trial: not every worker gave its empty placement"
        measure_trial "$run_dir" "$trial" "$phases" || outcome=1
    fi
    echo "Step 6 at $(instant): bench record stops, the logs are collected, the indexing, the copies and the resource use measured and the trial recorded"
    stop_record
    cluster/collect.sh "$run_dir" "$trial" || { echo "Trial $trial: collect.sh did not copy every log"; outcome=1; }
    if $deployed; then
        "$BENCH" indexing "$run_dir" "$trial" || { echo "Trial $trial: bench indexing has no measures"; outcome=1; }
        "$BENCH" copies "$run_dir" "$trial" || { echo "Trial $trial: bench copies has no measures"; outcome=1; }
        "$BENCH" usage "$run_dir" "$trial" || { echo "Trial $trial: bench usage has no resource use"; outcome=1; }
    fi
    "$BENCH" manifest trial "$run_dir" "$trial" || echo "Trial $trial: bench manifest trial failed"
    return "$outcome"
}

measure_trial() {
    local run_dir=$1 trial=$2 phases=$3
    echo "Step 2 at $(instant): the leader seeds the corpus; waiting for its $(corpus_books) books to be PUBLISHED"
    "$BENCH" wait PUBLISHED "$(corpus_books)" "$PHASE_TIMEOUT_SECONDS" \
        || { echo "Trial $trial: the corpus was not published within $PHASE_TIMEOUT_SECONDS s"; return 1; }
    echo "Step 3 at $(instant): every query instance ready on the index version, and in grid a safe cluster"
    "$BENCH" ready "$(operational_gateway)" "$PHASE_TIMEOUT_SECONDS" \
        || { echo "Trial $trial: not ready within $PHASE_TIMEOUT_SECONDS s"; return 1; }
    "$BENCH" placement "$run_dir" loaded "$trial" || echo "Trial $trial: not every worker gave its loaded placement"
    echo "Step 4 at $(instant): checks equivalence on every instance"
    mkdir -p "$run_dir/equivalence"
    "$CHECKS" equivalence "$CORPUS_QUERIES" --output "$run_dir/equivalence/$trial.json" \
        || { echo "Trial $trial: checks equivalence failed, so nothing is timed"; return 1; }
    [[ $phases == "$WITH_SEARCH" ]] || return 0
    search_phases "$run_dir" "$trial"
}

search_phases() {
    local run_dir=$1 trial=$2 clients gateways
    gateways=$(public_gateways)
    for clients in $CLIENTS_LIST; do
        echo "Step 5 at $(instant): $clients clients on $gateways"
        "$BENCH" load "$gateways" "$run_dir" "$clients" "$trial-clients-$clients" \
            || { echo "Trial $trial: the phase of $clients clients failed"; return 1; }
    done
    "$BENCH" search-latency "$run_dir" "$trial" || { echo "Trial $trial: bench search-latency has no measures"; return 1; }
}

start_record() {
    "$BENCH" record "$1" < /dev/null &
    record_pid=$!
}

stop_record() {
    if [[ -n $record_pid ]] && kill -0 "$record_pid" 2> /dev/null; then
        pkill -TERM -P "$record_pid" 2> /dev/null || true
        kill -TERM "$record_pid" 2> /dev/null || true
        wait "$record_pid" 2> /dev/null || true
    fi
    record_pid=""
}
