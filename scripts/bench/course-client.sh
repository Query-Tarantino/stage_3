#!/usr/bin/env bash
set -euo pipefail

readonly CALLER_DIRECTORY=$PWD
cd "$(dirname "${BASH_SOURCE[0]}")/../.."
source cluster/lib.sh

readonly WRONG_USAGE=2
readonly CONFIGURATION=W4
readonly CANDIDATES=mirror
readonly PHASE_TIMEOUT_SECONDS="${TARANTINO_PHASE_TIMEOUT_SECONDS:-1800}"
readonly RUNS_DIR=benchmarks/runs
readonly BENCH=cluster/bench.sh
readonly CHECKS=cluster/checks.sh
readonly CLIENT_SECONDS=900
readonly KILL_AFTER_SECONDS=30
readonly STOPPED_AT_LIMIT=124
readonly KILLED_AT_LIMIT=137
readonly CLIENT_JAR_SHA256=fed53e274468d61e478b21d6e3b56532ea9b7134b85b3fdabdb4f5ab0395155d
readonly CLIENT_CONTAINER=course-client
readonly CLUSTER_SCRIPTS=(
    cluster/teardown.sh
    cluster/deploy.sh
    cluster/collect.sh
    cluster/sync-mirror.sh
    "$BENCH"
    "$CHECKS"
)

fail_usage() {
    echo "Usage: $0 <local|grid> <path to load-test.jar> [--dry-run]" >&2
    exit "$WRONG_USAGE"
}

fail() {
    echo "course-client: $1" >&2
    exit 1
}

resolve_path() {
    local target=$1 candidate dir
    if [[ $target == /* ]]; then
        candidate=$target
    else
        candidate=$CALLER_DIRECTORY/$target
    fi
    dir=$(cd "$(dirname "$candidate")" 2>/dev/null && pwd) || fail "directory not found for JAR: $target"
    echo "$dir/$(basename "$candidate")"
}

n1_address() {
    local address
    address=$(sed -n 's/^TARANTINO_ADDRESS_n1=//p' "$INVENTORY" | tail -n 1 | tr -d "\"'\r")
    [[ -n $address ]] && echo "$address"
}

public_port() {
    local port=
    if [[ -f $RESOURCES ]]; then
        port=$(file_value "$RESOURCES" TARANTINO_PUBLIC_PORT | tail -n 1 | tr -d "\"'\r")
    fi
    echo "${port:-$DEFAULT_PUBLIC_PORT}"
}

n1_public_url() {
    local address
    address=$(n1_address) || return 1
    echo "http://$address:$(public_port)"
}

n1_operational_url() {
    local address
    address=$(n1_address) || return 1
    echo "http://$address:$OPERATIONS_PORT"
}

jar_sha256() {
    local file=$1
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum "$file" | cut -d ' ' -f 1
    else
        shasum -a 256 "$file" | cut -d ' ' -f 1
    fi
}

state_hypotheses() {
    local design=$1
    echo "Expected behaviour ($design, $CONFIGURATION):"
    echo "  H1: the course load client runs its full ramp against the public gateway of n1 without modification except the address"
    echo "  H2: every /documents/{words} request logged by the gateways answers identically to GET /search (checks documents exits 0 and writes documents.json)"
    echo "  H3: client stdout is saved to course-client.log with one status line per minute; the run records the JAR SHA-256 and exact command"
}

print_plan() {
    local design=$1 jar_path=$2
    state_hypotheses "$design"
    echo "Deploy: design $design at $CONFIGURATION with TARANTINO_CANDIDATES=$CANDIDATES, wait until all books of $CORPUS_CHECKSUMS are PUBLISHED and ready"
    echo "Client: java -jar load-test.jar http://<address of n1>:<TARANTINO_PUBLIC_PORT> using Java from $BENCH_IMAGE (JAR: $jar_path, SHA-256 $CLIENT_JAR_SHA256 required), stopped at $CLIENT_SECONDS s: it never ends, and its ramp takes about 13 to 14 min"
    echo "Outputs: course-client.log, collected gateway logs, and documents.json from checks documents"
}

require_client_jar() {
    local jar_path=$1
    [[ -f $jar_path && -r $jar_path ]] || fail "course client JAR not found or unreadable: $jar_path"
    [[ $(jar_sha256 "$jar_path") == "$CLIENT_JAR_SHA256" ]] \
        || fail "$jar_path is not the course client built from the professors' JDK9+ source (SHA-256 $CLIENT_JAR_SHA256)"
}

require_inputs() {
    local jar_abs=$1 script file
    require_client_jar "$jar_abs"
    for script in "${CLUSTER_SCRIPTS[@]}"; do
        [[ -x $script ]] || fail "$script is missing or not executable"
    done
    for file in "$INVENTORY" "$CORPUS_CHECKSUMS"; do
        [[ -f $file ]] || fail "$file is missing"
    done
    n1_address > /dev/null 2>&1 || fail "$INVENTORY gives no TARANTINO_ADDRESS_n1"
    cluster/sync-mirror.sh --check < /dev/null || fail "the mirror of some node does not match $CORPUS_CHECKSUMS"
}

stopped_at_limit() {
    local outcome=$1 elapsed_seconds=$2
    (( outcome == STOPPED_AT_LIMIT || outcome == KILLED_AT_LIMIT )) && (( elapsed_seconds >= CLIENT_SECONDS ))
}

run_course_client() {
    local jar_abs=$1 public_url=$2 run_dir=$3 image outcome=0 started_at
    image="$BENCH_IMAGE:$(repository_commit "$PWD")"
    docker rm -f "$CLIENT_CONTAINER" > /dev/null 2>&1 || true
    started_at=$SECONDS
    timeout --kill-after="$KILL_AFTER_SECONDS" "$CLIENT_SECONDS" docker run --rm --pull never --network host --name "$CLIENT_CONTAINER" \
        --user "$(id -u):$(id -g)" \
        --volume /etc/passwd:/etc/passwd:ro \
        --volume /etc/group:/etc/group:ro \
        --volume "$jar_abs:/course-client/load-test.jar:ro" \
        --entrypoint java \
        "$image" \
        -jar /course-client/load-test.jar "$public_url" \
        2>&1 | tee "$run_dir/course-client.log" || outcome=$?
    docker rm -f "$CLIENT_CONTAINER" > /dev/null 2>&1 || true
    if stopped_at_limit "$outcome" "$(( SECONDS - started_at ))"; then
        echo "course-client: the client never ends, so it was stopped at $CLIENT_SECONDS s, after its ramp"
        return 0
    fi
    return "$outcome"
}

run_steps() {
    local design=$1 jar_abs=$2 jar_hash=$3 run_dir=$4 public_url=$5 operational_url=$6 book_count exit_code=0
    state_hypotheses "$design"
    echo "course_client_jar=$jar_abs"
    echo "course_client_jar_sha256=$jar_hash"
    echo "course_client_command=java -jar load-test.jar $public_url"
    echo "Corpus: cluster/sync-mirror.sh --check matched $CORPUS_CHECKSUMS before deployment"

    book_count=$(grep -c '[^[:space:]]' "$CORPUS_CHECKSUMS")
    "$BENCH" wait PUBLISHED "$book_count" "$PHASE_TIMEOUT_SECONDS" < /dev/null \
        || { echo "course-client: corpus ($book_count books) was not published within $PHASE_TIMEOUT_SECONDS s" >&2; return 1; }
    "$BENCH" ready "$operational_url" "$PHASE_TIMEOUT_SECONDS" < /dev/null \
        || { echo "course-client: query instances did not become ready within $PHASE_TIMEOUT_SECONDS s" >&2; return 1; }

    if ! run_course_client "$jar_abs" "$public_url" "$run_dir"; then
        echo "course-client: load-test.jar exited non-zero" >&2
        exit_code=1
    fi

    if ! cluster/collect.sh "$run_dir" < /dev/null; then
        echo "course-client: collect.sh did not copy every log" >&2
        exit_code=1
    fi

    if ! "$CHECKS" documents "$run_dir" < /dev/null; then
        echo "course-client: checks documents reported mismatches or failed" >&2
        exit_code=1
    fi

    return "$exit_code"
}

measure() {
    local design=$1 jar_path=$2 jar_abs jar_hash public_url operational_url run_id run_dir exit_code=0
    jar_abs=$(resolve_path "$jar_path")
    require_inputs "$jar_abs"
    jar_hash=$(jar_sha256 "$jar_abs")

    cluster/teardown.sh < /dev/null || fail "teardown failed"
    TARANTINO_CANDIDATES=$CANDIDATES cluster/deploy.sh "$design" "$CONFIGURATION" < /dev/null || fail "deploy failed"

    export_lab_defaults
    public_url=$(n1_public_url) || fail "$INVENTORY gives no TARANTINO_ADDRESS_n1"
    operational_url=$(n1_operational_url) || fail "$INVENTORY gives no TARANTINO_ADDRESS_n1"

    run_id=$("$BENCH" manifest start "$RUNS_DIR" "course-client-$design" 0 -- "$0" "$design" "$jar_path" < /dev/null \
        | tr -d '\r' | tail -n 1) || fail "bench manifest start failed"
    run_dir=$RUNS_DIR/$run_id
    echo "Opened run $(basename "$run_dir")"

    run_steps "$design" "$jar_abs" "$jar_hash" "$run_dir" "$public_url" "$operational_url" 2>&1 | tee -a "$run_dir/log.txt" || exit_code=$?
    "$BENCH" manifest finish "$run_dir" < /dev/null || echo "course-client: bench manifest finish failed" >&2
    return "$exit_code"
}

main() {
    local jar_abs
    if (( $# < 2 || $# > 3 )); then
        fail_usage
    fi
    case $1 in
        local | grid) ;;
        *) fail_usage ;;
    esac
    [[ -n $2 ]] || fail_usage
    if (( $# == 3 )); then
        [[ $3 == --dry-run ]] || fail_usage
        jar_abs=$(resolve_path "$2")
        require_client_jar "$jar_abs"
        print_plan "$1" "$jar_abs"
        return 0
    fi
    measure "$1" "$2"
}

main "$@"
