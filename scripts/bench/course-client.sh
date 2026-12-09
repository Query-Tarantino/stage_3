#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."

readonly WRONG_USAGE=2
readonly CONFIGURATION=W4
readonly CANDIDATES=tranche1_ids.txt
readonly TRANCHE_1=workload/$CANDIDATES
readonly CORPUS_SHA=workload/corpus.sha256
readonly PUBLISH_TIMEOUT_SECONDS=1800
readonly RUNS_DIR=benchmarks/runs
readonly INVENTORY=cluster/inventory.env
readonly BENCH=cluster/bench.sh
readonly CHECKS=cluster/checks.sh
readonly CLIENT_COPY=target/course-client/load-test.jar
readonly CLIENT_LOG=course-client.log
readonly CLUSTER_SCRIPTS=(cluster/teardown.sh cluster/deploy.sh cluster/collect.sh cluster/sync-mirror.sh "$BENCH" "$CHECKS")

fail_usage() {
    echo "Usage: $0 <local|grid> <path to load-test.jar> [--dry-run]" >&2
    exit "$WRONG_USAGE"
}

fail() {
    echo "course-client: $1" >&2
    exit 1
}

print_plan() {
    local design=$1
    echo "Deploy: design $design at $CONFIGURATION with TARANTINO_CANDIDATES=$CANDIDATES, and wait for tranche 1 to be published"
    echo "Client: the course's load-test.jar, unchanged, run with the Java of tarantino-bench as java -jar load-test.jar <public URL of n1> for its whole ramp, into $CLIENT_LOG; its SHA-256 and command go into log.txt"
    echo "Then: cluster/collect.sh brings the gateway logs, and checks documents asks every /documents/ path of them again, through the gateway and at every ready instance, into documents.json"
}

require_inputs() {
    local jar=$1 script file
    [[ -f $jar ]] || fail "$jar is not a file"
    for script in "${CLUSTER_SCRIPTS[@]}"; do
        [[ -x $script ]] || fail "$script is missing or not executable"
    done
    for file in "$INVENTORY" "$TRANCHE_1"; do
        [[ -f $file ]] || fail "$file is missing"
    done
    cluster/sync-mirror.sh --check < /dev/null || fail "the mirror of some node does not match $CORPUS_SHA"
}

public_url() {
    bash -c 'source cluster/lib.sh && export_lab_defaults && printf %s "$TARANTINO_PUBLIC_URL"' < /dev/null
}

measure() {
    local design=$1 jar=$2 url run_id run_dir
    require_inputs "$jar"
    url=$(public_url)
    [[ -n $url ]] || fail "$INVENTORY gives no public URL of n1"
    cluster/teardown.sh < /dev/null || fail "teardown failed"
    TARANTINO_CANDIDATES=$CANDIDATES cluster/deploy.sh "$design" "$CONFIGURATION" < /dev/null || fail "deploy failed"
    run_id=$("$BENCH" manifest start "$RUNS_DIR" "course-client-$design" 0 -- "$0" "$design" "$jar" < /dev/null) \
        || fail "bench manifest start failed"
    run_dir=$RUNS_DIR/$run_id
    run_steps "$design" "$jar" "$url" "$run_dir" 2>&1 | tee -a "$run_dir/log.txt"
}

run_steps() {
    local design=$1 jar=$2 url=$3 run_dir=$4 exit_code=0
    print_plan "$design"
    run_client "$jar" "$url" "$run_dir" || exit_code=$?
    if ! cluster/collect.sh "$run_dir" < /dev/null; then
        echo "course-client: collect.sh did not copy every log" >&2
        exit_code=1
    fi
    "$CHECKS" documents "$run_dir" < /dev/null || { echo "course-client: checks documents failed" >&2; exit_code=1; }
    "$BENCH" manifest finish "$run_dir" < /dev/null || echo "course-client: bench manifest finish failed" >&2
    return "$exit_code"
}

run_client() {
    local jar=$1 url=$2 run_dir=$3 exit_code=0
    echo "Corpus: cluster/sync-mirror.sh --check found every node's mirror matching $CORPUS_SHA before the deployment"
    "$BENCH" wait PUBLISHED "$(grep -c '[0-9]' "$TRANCHE_1")" "$PUBLISH_TIMEOUT_SECONDS" < /dev/null \
        || { echo "course-client: tranche 1 was not published within $PUBLISH_TIMEOUT_SECONDS s" >&2; return 1; }
    mkdir -p "$(dirname "$CLIENT_COPY")"
    cp "$jar" "$CLIENT_COPY"
    echo "Course client: sha256 $(sha256sum "$jar" | cut -d ' ' -f 1) of $jar; command java -jar load-test.jar $url"
    bash -c 'source cluster/lib.sh && run_from_bench_image "$1" "$2"' _ "$CLIENT_COPY" "$url" \
        > "$run_dir/$CLIENT_LOG" 2>&1 < /dev/null || exit_code=$?
    rm -f "$CLIENT_COPY"
    echo "Course client: ended with exit code $exit_code; its output is in $CLIENT_LOG"
    return "$exit_code"
}

main() {
    (( $# == 2 || $# == 3 )) || fail_usage
    [[ $1 == local || $1 == grid ]] || fail_usage
    if (( $# == 3 )); then
        [[ $3 == --dry-run ]] || fail_usage
        print_plan "$1"
        return 0
    fi
    measure "$1" "$2"
}

main "$@"
