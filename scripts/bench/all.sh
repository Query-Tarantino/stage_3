#!/usr/bin/env bash
set -uo pipefail

readonly WRONG_USAGE=2

if (( BASH_VERSINFO[0] < 4 || (BASH_VERSINFO[0] == 4 && BASH_VERSINFO[1] < 4) )); then
    echo "all.sh needs Bash 4.4 or later" >&2
    exit "$WRONG_USAGE"
fi

readonly CALLER_DIRECTORY=$PWD
cd "$(dirname "${BASH_SOURCE[0]}")/../.." || exit 1

readonly BLOCKS=(comparison behaviour faults six)
readonly DESIGNS=(local grid)
readonly REPETITIONS="${TARANTINO_REPETITIONS:-3}"
readonly COMPARISON_SCRIPTS=(design-comparison grid-backups)
readonly BEHAVIOUR_SCRIPTS=(index-freshness routing-trace role-rotation)
readonly COURSE_CLIENT=course-client
readonly FAULT_SCENARIOS=(F1-one-node F2-two-nodes L1-majority-loss)
declare -rA FAULT_RUNS=([F1-one-node]=3 [F2-two-nodes]=1 [L1-majority-loss]=1)
readonly SIX_SCENARIO=F3-three-nodes
readonly SIX_RUNS=2
readonly SIX_NODES=6
readonly CUTS="C1-cold-restart; P1-worker-process; F1p-one-node-paused; doc-replicas; W2P4; index-batch; the 64-client phase; the second and third runs of F2-two-nodes; the second and third repetitions of routing-trace; search phases of 10 s of warmup and 30 s of measurement"
readonly RUNS_DIR=benchmarks/runs
readonly SESSION_ENV="$HOME/tarantino/session.env"
readonly INVENTORY=cluster/inventory.env
readonly BENCH=cluster/bench.sh
readonly IMAGES=(querytarantino/tarantino-worker querytarantino/tarantino-control querytarantino/tarantino-gateway)
readonly BENCH_IMAGE=querytarantino/tarantino-bench
readonly GIT_IMAGE=alpine/git:v2.56.1
readonly OFFICIAL_REPETITIONS=(3 5)
readonly SHARED_PATHS=(common worker services cluster workload)
readonly RUNS_HEADER=$'step\texit_code\truns'
readonly TEE_WAIT_SECONDS=30
readonly SYNC_MIRROR=cluster/sync-mirror.sh
readonly CORPUS_SHA=workload/corpus.sha256
readonly ALLOWED_VARIABLE=TARANTINO_REPETITIONS
readonly SSH_OPTIONS=(-o BatchMode=yes -o ConnectTimeout=5)

dry_run=false
only_block=""
course_client_jar=""
only_design=""
only_scripts=()

usage() {
    local IFS='|'
    echo "Usage: $0 [--dry-run] [--only ${BLOCKS[*]}] [--design ${DESIGNS[*]}] [--script <script>]... [--course-client <path to load-test.jar>]" >&2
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
                (( $# > 1 )) && [[ $2 != *[[:space:]]* ]] || usage
                course_client_jar=$(absolute "$2")
                shift
                ;;
            --design)
                (( $# > 1 )) && [[ " ${DESIGNS[*]} " == *" $2 "* ]] || usage
                only_design=$2
                shift
                ;;
            --script)
                (( $# > 1 )) && [[ $2 =~ ^[A-Za-z0-9-]+$ ]] || usage
                only_scripts+=("$2")
                shift
                ;;
            *) usage ;;
        esac
        shift
    done
    [[ " ${OFFICIAL_REPETITIONS[*]} " == *" $REPETITIONS "* ]] \
        || { echo "TARANTINO_REPETITIONS must be one of ${OFFICIAL_REPETITIONS[*]} (SPEC 9), not $REPETITIONS" >&2; exit "$WRONG_USAGE"; }
}

absolute() {
    if [[ $1 == /* ]]; then
        echo "$1"
    else
        echo "$CALLER_DIRECTORY/$1"
    fi
}

repo_git() {
    if command -v git > /dev/null; then
        git "$@"
    else
        docker run --rm -u "$(id -u):$(id -g)" -v "$PWD:/git" -w /git "$GIT_IMAGE" -c safe.directory=/git "$@"
    fi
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
                        echo "scripts/chaos/$scenario.sh $design --run $run"
                    done
                done
            done
            printf 'fault-summary %s this-commit\n' "${DESIGNS[@]}"
            ;;
        six)
            for (( run = 1; run <= SIX_RUNS; run++ )); do
                for design in "${DESIGNS[@]}"; do
                    echo "scripts/chaos/$SIX_SCENARIO.sh $design --run $run"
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
            echo "skipped six: the session has $(node_count) nodes, not $SIX_NODES"
            continue
        fi
        steps_of "$block" | selected_steps
    done < <(selected_blocks)
}

selected_steps() {
    local step fields script design
    while read -r step; do
        read -r -a fields <<< "$step"
        script=$(basename "${fields[0]}" .sh)
        design=$(design_of "${fields[@]:1}")
        [[ -z $only_design || -z $design || $design == "$only_design" ]] || continue
        (( ${#only_scripts[@]} == 0 )) || [[ " ${only_scripts[*]} " == *" $script "* ]] || continue
        echo "$step"
    done
}

design_of() {
    local field
    for field in "$@"; do
        if [[ " ${DESIGNS[*]} " == *" $field "* ]]; then
            echo "$field"
            return
        fi
    done
}

fault_runs() {
    local design=$1 commit=$2 scenario
    for scenario in "${FAULT_SCENARIOS[@]}" "$SIX_SCENARIO"; do
        compgen -G "$RUNS_DIR/*-$scenario-$design-r[0-9]*-$commit" || true
    done
}

compatible_fault_runs() {
    local design=$1 run run_commit
    while read -r run; do
        run_commit=${run##*-}
        if ! repo_git cat-file -e "$run_commit^{commit}" 2> /dev/null; then
            echo "Left out of the fault summary: $run, whose commit $run_commit is not in this clone" >&2
        elif repo_git diff --quiet "$run_commit" HEAD -- "${SHARED_PATHS[@]}" 2> /dev/null; then
            echo "$run"
        else
            echo "Left out of the fault summary: $run, whose commit differs under ${SHARED_PATHS[*]}" >&2
        fi
    done < <(fault_runs "$design" '[0-9a-f]*')
}

course_client_refusal() {
    local refusal
    [[ -f $course_client_jar ]] || { echo "block behaviour needs --course-client <path to load-test.jar>"; return; }
    refusal=$("scripts/bench/$COURSE_CLIENT.sh" "${DESIGNS[0]}" "$course_client_jar" --dry-run 2>&1 > /dev/null) \
        || echo "${refusal#"$COURSE_CLIENT: "}"
}

filter_refusals() {
    local blocks planned script
    blocks=" $(selected_blocks | tr '\n' ' ') "
    planned=$(steps)
    if [[ -n $only_design && $blocks == *" comparison "* ]]; then
        echo "--design narrows blocks behaviour, faults and six: each script of block comparison runs both designs"
    fi
    if (( ${#only_scripts[@]} > 0 )) && [[ $blocks == *" faults "* || $blocks == *" six "* ]]; then
        echo "--script cannot narrow blocks faults and six, whose bench fault-summary reads every run of the block"
    fi
    for script in "${only_scripts[@]}"; do
        grep -Eq "(^|/)$script\.sh( |$)" <<< "$planned" || echo "--script $script names no step of the selected blocks"
    done
    [[ -n $planned ]] || echo "the filters leave no step to run"
}

refusals() {
    local commit full_commit lab_network session_commit overrides changes
    commit=$(repo_git rev-parse --short HEAD) || { echo "git cannot read this clone"; return; }
    full_commit=$(repo_git rev-parse HEAD)
    lab_network=$(source "$SESSION_ENV" 2> /dev/null && echo "${LAB_NETWORK_RUN_ID:-}")
    session_commit=${lab_network##*-}
    [[ -n $lab_network && $full_commit == "$session_commit"* ]] || echo "the session in $SESSION_ENV was not started at $commit"
    repo_git fetch -q origin dev && repo_git merge-base --is-ancestor HEAD origin/dev || echo "$commit is not on origin/dev"
    changes=$(repo_git status --porcelain -- ":(top,exclude)$RUNS_DIR") || changes="git status failed"
    [[ -z $changes ]] || echo "git status shows changes outside $RUNS_DIR"
    overrides=$(compgen -e | grep '^TARANTINO_' | grep -vx "$ALLOWED_VARIABLE" | tr '\n' ' ')
    [[ -z $overrides ]] || echo "the operator machine exports $overrides; unset them"
    [[ -x $BENCH ]] || echo "$BENCH is missing or not executable"
    docker image inspect "$BENCH_IMAGE:$full_commit" > /dev/null 2>&1 || echo "this machine lacks $BENCH_IMAGE:$full_commit"
    filter_refusals
    if [[ $(steps) == *"$COURSE_CLIENT.sh"* ]]; then
        course_client_refusal
    fi
    if [[ $only_block == six ]] && (( $(node_count) < SIX_NODES )); then
        echo "block six needs a session with $SIX_NODES nodes"
    fi
    node_refusals "$full_commit"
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
    done
    if [[ ! -x $SYNC_MIRROR ]]; then
        echo "$SYNC_MIRROR is missing or not executable"
    elif ! "$SYNC_MIRROR" --check < /dev/null > /dev/null; then
        echo "$SYNC_MIRROR --check finds a mirror that does not match $CORPUS_SHA; its errors above name the node"
    fi
}

run_step() {
    local step=$1 runs_file=$2 before after exit_code new_runs design scope commit runs command
    before=$(ls -1 "$RUNS_DIR")
    echo "=== $step"
    if [[ $step == skipped* ]]; then
        printf '%s\t-\t-\n' "$step" >> "$runs_file"
        return 0
    fi
    if [[ $step == fault-summary* ]]; then
        read -r _ design scope <<< "$step"
        if [[ $scope == this-commit ]]; then
            commit=$(repo_git rev-parse --short HEAD)
            mapfile -t runs < <(fault_runs "$design" "$commit")
        else
            mapfile -t runs < <(compatible_fault_runs "$design")
        fi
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

wait_for_log() {
    local waited
    for (( waited = 0; waited < TEE_WAIT_SECONDS; waited++ )); do
        kill -0 "$1" 2> /dev/null || return 0
        sleep 1
    done
}

main() {
    read_flags "$@"
    local refused reason failed=0 run_id step tee_process
    mapfile -t planned < <(steps)
    if $dry_run; then
        printf '%s\n' "${planned[@]}"
        echo "Cut to fit the lab's timetable (SPEC 9): $CUTS"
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
    echo "$RUNS_HEADER" > "$RUNS_DIR/$run_id/runs.txt"
    exec > >(tee -a "$RUNS_DIR/$run_id/log.txt") 2>&1
    tee_process=$!
    for step in "${planned[@]}"; do
        run_step "$step" "$RUNS_DIR/$run_id/runs.txt" || failed=$((failed + 1))
    done
    "$BENCH" manifest finish "$RUNS_DIR/$run_id" < /dev/null
    echo "Campaign $run_id: ${#planned[@]} steps, $failed failed; see $RUNS_DIR/$run_id/runs.txt"
    exec > /dev/null 2>&1
    wait_for_log "$tee_process"
    (( failed == 0 ))
}

main "$@"
