#!/usr/bin/env bash
set -uo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.." || exit 1

readonly WRONG_USAGE=2
readonly BLOCKS=(comparison behaviour faults six)
readonly DESIGNS=(local grid)
readonly REPETITIONS="${TARANTINO_REPETITIONS:-3}"
readonly COMPARISON_SCRIPTS=(design-comparison grid-backups index-batch doc-replicas)
readonly BEHAVIOUR_SCRIPTS=(index-freshness routing-trace role-rotation)
readonly COURSE_CLIENT=course-client
readonly FAULT_SCENARIOS=(F1-one-node F1p-one-node-paused F2-two-nodes L1-majority-loss)
declare -rA FAULT_RUNS=([F1-one-node]=3 [F1p-one-node-paused]=1 [F2-two-nodes]=3 [L1-majority-loss]=1)
readonly SIX_SCENARIO=F3-three-nodes
readonly SIX_RUNS=2
readonly SIX_NODES=6
readonly CUTS="F1p-one-node-paused; doc-replicas; W2P4; index-batch; the 64-client phase; the third run of F2-two-nodes"
readonly RUNS_DIR=benchmarks/runs
readonly SESSION_ENV="$HOME/tarantino/session.env"
readonly INVENTORY=cluster/inventory.env
readonly BENCH=cluster/bench.sh
readonly IMAGES=(querytarantino/tarantino-worker querytarantino/tarantino-control querytarantino/tarantino-gateway)
readonly WORKER_IMAGE=querytarantino/tarantino-worker
readonly MIRROR_VOLUME=mirror
readonly CORPUS_SHA=workload/corpus.sha256
readonly ALLOWED_VARIABLE=TARANTINO_REPETITIONS
readonly SSH_OPTIONS=(-o BatchMode=yes -o ConnectTimeout=5)

dry_run=false
only_block=""
course_client_jar=""

usage() {
    local IFS='|'
    echo "Usage: $0 [--dry-run] [--only ${BLOCKS[*]}] [--course-client <path to load-test.jar>]" >&2
    exit "$WRONG_USAGE"
}

read_flags() {
    while (( $# > 0 )); do
        case $1 in
            --dry-run) dry_run=true ;;
            --only)
                (( $# > 1 )) && [[ " ${BLOCKS[*]} " == *" $2 "* ]] || usage
                only_block=$2
                shift
                ;;
            --course-client)
                (( $# > 1 )) || usage
                course_client_jar=$2
                shift
                ;;
            *) usage ;;
        esac
        shift
    done
    [[ $REPETITIONS =~ ^[1-9][0-9]*$ ]] || { echo "TARANTINO_REPETITIONS must be a positive integer" >&2; exit "$WRONG_USAGE"; }
}

selected_blocks() {
    if [[ -n $only_block ]]; then
        echo "$only_block"
    else
        printf '%s\n' "${BLOCKS[@]}"
    fi
}

node_count() {
    [[ -f $INVENTORY ]] || { echo 0; return; }
    (source "$INVENTORY" && read -r -a nodes <<< "${TARANTINO_NODES:-}" && echo "${#nodes[@]}")
}

steps_of() {
    local repetition script design scenario run runs
    case $1 in
        comparison)
            for (( repetition = 1; repetition <= REPETITIONS; repetition++ )); do
                for script in "${COMPARISON_SCRIPTS[@]}"; do
                    echo "scripts/bench/$script.sh --repetition $repetition"
                done
            done
            ;;
        behaviour)
            for design in "${DESIGNS[@]}"; do
                for script in "${BEHAVIOUR_SCRIPTS[@]}"; do
                    echo "scripts/bench/$script.sh $design"
                done
                echo "scripts/bench/$COURSE_CLIENT.sh $design ${course_client_jar:-<path to load-test.jar>}"
            done
            ;;
        faults)
            for scenario in "${FAULT_SCENARIOS[@]}"; do
                runs=${FAULT_RUNS[$scenario]}
                for (( run = 1; run <= runs; run++ )); do
                    for design in "${DESIGNS[@]}"; do
                        echo "scripts/chaos/$scenario.sh $design"
                    done
                done
            done
            printf 'fault-summary %s this-commit\n' "${DESIGNS[@]}"
            ;;
        six)
            for (( run = 1; run <= SIX_RUNS; run++ )); do
                for design in "${DESIGNS[@]}"; do
                    echo "scripts/chaos/$SIX_SCENARIO.sh $design"
                done
            done
            printf 'fault-summary %s every-commit\n' "${DESIGNS[@]}"
            ;;
    esac
}

steps() {
    local block
    while read -r block; do
        if [[ $block == six && -z $only_block ]] && (( $(node_count) < SIX_NODES )); then
            continue
        fi
        steps_of "$block"
    done < <(selected_blocks)
}

fault_runs() {
    local design=$1 commit=$2 scenario
    for scenario in "${FAULT_SCENARIOS[@]}" "$SIX_SCENARIO"; do
        compgen -G "$RUNS_DIR/*-$scenario-$design-r[0-9]*-$commit" || true
    done
}

refusals() {
    local commit lab_network overrides
    commit=$(git rev-parse --short HEAD)
    lab_network=$(grep -oE '[0-9]{8}-[0-9]{6}-lab-network-[0-9a-f]+' "$SESSION_ENV" 2>/dev/null | head -n 1)
    [[ $lab_network == *-"$commit" ]] || echo "the session in $SESSION_ENV was not started at $commit"
    git fetch -q origin dev && git merge-base --is-ancestor HEAD origin/dev || echo "$commit is not on origin/dev"
    [[ -z $(git status --porcelain -- ":(top,exclude)$RUNS_DIR") ]] || echo "git status shows changes outside $RUNS_DIR"
    overrides=$(compgen -e | grep '^TARANTINO_' | grep -vx "$ALLOWED_VARIABLE" | tr '\n' ' ')
    [[ -z $overrides ]] || echo "the operator machine exports $overrides; unset them"
    [[ -x $BENCH ]] || echo "$BENCH is missing"
    if steps | grep -qF "$COURSE_CLIENT.sh" && [[ ! -f $course_client_jar ]]; then
        echo "block behaviour needs --course-client <path to load-test.jar>"
    fi
    if [[ $only_block == six ]] && (( $(node_count) < SIX_NODES )); then
        echo "block six needs a session with $SIX_NODES nodes"
    fi
    node_refusals "$(git rev-parse HEAD)"
}

node_refusals() {
    local full_commit=$1 node address_variable address image nodes
    [[ -f $INVENTORY ]] || { echo "$INVENTORY is missing: start the session with cluster/session.sh start"; return; }
    source "$INVENTORY"
    read -r -a nodes <<< "${TARANTINO_NODES:-}"
    for node in "${nodes[@]}"; do
        address_variable="TARANTINO_ADDRESS_$node"
        address=${!address_variable:-}
        if ! ssh -n "${SSH_OPTIONS[@]}" "$address" true 2> /dev/null; then
            echo "$node ($address) does not answer over SSH"
            continue
        fi
        for image in "${IMAGES[@]}"; do
            ssh -n "${SSH_OPTIONS[@]}" "$address" docker image inspect "$image:$full_commit" > /dev/null 2>&1 \
                || echo "$node lacks $image:$full_commit"
        done
        mirror_checksums | ssh "${SSH_OPTIONS[@]}" "$address" docker run --rm -i -v "$MIRROR_VOLUME:/mirror:ro" -w /mirror \
            "$WORKER_IMAGE:$full_commit" sha256sum -c --quiet > /dev/null 2>&1 \
            || echo "the mirror of $node does not match $CORPUS_SHA"
    done
}

mirror_checksums() {
    awk '{print $2 "  " $1 "/pg" $1 ".txt"}' "$CORPUS_SHA"
}

run_step() {
    local step=$1 runs_file=$2 before after exit_code new_runs design scope commit runs command
    before=$(ls -1 "$RUNS_DIR")
    echo "=== $step"
    if [[ $step == fault-summary* ]]; then
        read -r _ design scope <<< "$step"
        commit=$([[ $scope == this-commit ]] && git rev-parse --short HEAD || echo '[0-9a-f]*')
        mapfile -t runs < <(fault_runs "$design" "$commit")
        "$BENCH" fault-summary "${runs[@]}" < /dev/null
    else
        read -r -a command <<< "$step"
        "${command[@]}" < /dev/null
    fi
    exit_code=$?
    after=$(ls -1 "$RUNS_DIR")
    new_runs=$(comm -13 <(echo "$before") <(echo "$after") | paste -sd, -)
    printf '%s\t%s\t%s\n' "$step" "$exit_code" "${new_runs:--}" >> "$runs_file"
    return "$exit_code"
}

main() {
    read_flags "$@"
    local refused reason failed=0 run_id step
    mapfile -t planned < <(steps)
    if $dry_run; then
        printf '%s\n' "${planned[@]}"
        echo "Cuts, in this order, if the timetable F4 measures does not fit: $CUTS"
    fi
    refused=$(refusals)
    if [[ -n $refused ]]; then
        echo "Not starting the campaign:" >&2
        while read -r reason; do
            echo "  - $reason" >&2
        done <<< "$refused"
        exit 1
    fi
    $dry_run && exit 0
    run_id=$("$BENCH" manifest start "$RUNS_DIR" campaign 0 -- "$0" "$@" < /dev/null) || exit 1
    exec > >(tee -a "$RUNS_DIR/$run_id/log.txt") 2>&1
    for step in "${planned[@]}"; do
        run_step "$step" "$RUNS_DIR/$run_id/runs.txt" || failed=$((failed + 1))
    done
    "$BENCH" manifest finish "$RUNS_DIR/$run_id" < /dev/null
    echo "Campaign $run_id: ${#planned[@]} steps, $failed failed; see $RUNS_DIR/$run_id/runs.txt"
    (( failed == 0 ))
}

main "$@"
