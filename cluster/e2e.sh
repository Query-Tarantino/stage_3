#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."
source cluster/lib.sh

readonly WRONG_USAGE=2
readonly CONFIGURATION=W4
readonly CANDIDATES=tranche1_ids.txt
readonly EXPECTED=workload/expected/tranche1-queries.json
readonly PHASE_TIMEOUT_SECONDS="${TARANTINO_PHASE_TIMEOUT_SECONDS:-1800}"
readonly RUNS_DIR=benchmarks/runs
readonly BENCH=cluster/bench.sh
readonly CHECKS=cluster/checks.sh

run_dir=""

fail_usage() {
    echo "Usage: $0 <local|grid>: deploy the design at $CONFIGURATION on the session's nodes and check that it all works end to end" >&2
    exit "$WRONG_USAGE"
}

instant() {
    date -u +%Y-%m-%dT%H:%M:%SZ
}

step() {
    local name=$1 outcome=PASS
    shift
    echo "=== $name at $(instant)"
    "$@" < /dev/null || outcome=FAIL
    echo "$outcome  $name"
    [[ $outcome == PASS ]]
}

tranche1_books() {
    grep -c '[0-9]' "workload/$CANDIDATES"
}

end_to_end_steps() {
    step "the $(tranche1_books) books of tranche 1 PUBLISHED" "$BENCH" wait PUBLISHED "$(tranche1_books)" "$PHASE_TIMEOUT_SECONDS" || return 1
    step "every instance ready on one index version, and a safe grid" "$BENCH" ready "$TARANTINO_OPERATIONAL_URL" "$PHASE_TIMEOUT_SECONDS" || return 1
    step "what each worker holds" "$BENCH" placement "$run_dir" loaded
    step "every instance and the gateway give the expected answers" "$CHECKS" equivalence "$EXPECTED" --output "$run_dir/equivalence.json"
    step "no book or batch lost between MongoDB, the documents and the index" "$BENCH" integrity "$run_dir"
    step "the API, its headers, the roles and ingestion through the gateway" "$CHECKS"
}

main() {
    (( $# == 1 )) || fail_usage
    case $1 in
        local | grid) ;;
        *) fail_usage ;;
    esac
    local design=$1 run_id failed deployed=PASS
    cluster/teardown.sh < /dev/null || echo "cluster/teardown.sh failed: the deployment may start over the old one's data"
    TARANTINO_CANDIDATES=$CANDIDATES cluster/deploy.sh "$design" "$CONFIGURATION" < /dev/null || deployed=FAIL
    export_lab_defaults
    run_id=$("$BENCH" manifest start "$RUNS_DIR" "e2e-$design" 0 -- "$0" "$design" < /dev/null | tr -d '\r' | tail -n 1)
    run_dir=$RUNS_DIR/$run_id
    echo "$deployed  deploy $design at $CONFIGURATION with tranche 1, before the run opened, so its manifest records this deployment" \
        | tee -a "$run_dir/log.txt"
    if [[ $deployed == PASS ]]; then
        end_to_end_steps 2>&1 | tee -a "$run_dir/log.txt" || true
    fi
    cluster/collect.sh "$run_dir" < /dev/null > /dev/null || echo "collect.sh did not copy every log"
    "$BENCH" manifest finish "$run_dir" < /dev/null > /dev/null || echo "bench manifest finish failed"
    echo "End to end on the lab, design $design, run $run_id:"
    grep -E '^(PASS|FAIL)  ' "$run_dir/log.txt"
    failed=$(grep -c '^FAIL  ' "$run_dir/log.txt" || true)
    (( failed == 0 ))
}

main "$@"
