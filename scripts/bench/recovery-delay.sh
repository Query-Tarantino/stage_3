#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."

readonly BENCH_JAR=bench/target/bench-1.0-SNAPSHOT.jar
readonly RUNS_DIR=benchmarks/runs
readonly WRONG_USAGE=2
readonly STAGE_2_RUN=20261106-073911-recovery-delay-c1376c7

state_hypotheses() {
    echo "Input: the runs of scripts/bench/queue-take.sh with both takes, rows 05 and 06 of SPEC 8.2 five times each, with scripts/recovery/recovery.env: TARANTINO_REQUEUE_SECONDS=10, TARANTINO_RECONCILE_SECONDS=3 and TARANTINO_HAZELCAST_FAILURE_SECONDS at its default, 10"
    echo "Each take's own hypotheses open its queue-take runs; these compare the two takes with each other and with Stage 2's run $STAGE_2_RUN, whose rows 04 and 05 are rows 05 and 06 here"
    echo "H1: in row 06 the median reclaim_delay is lower with transactional than with plain, and in row 05 it is not higher: there every take of the dead worker must come back for control to requeue nothing"
    echo "H2: control requeues a smaller share of the books a crash left behind with transactional than with plain, where it requeues every one"
    echo "H3: with transactional, the median reclaim_delay of row 06 is under 5 s, near Stage 2's activemq-persistent for that row (5.0 s), the other take that gave a dead consumer's messages back"
    echo "H4: with plain, the median requeue_delay of each row is within 2 s of Stage 2's hazelcast (11.8 and 11.7 s), which took its messages the same way"
}

main() {
    if (( $# == 0 )); then
        echo "Usage: $0 <recovery run dir>..." >&2
        exit "$WRONG_USAGE"
    fi
    local run_id run_dir
    run_id=$(java -jar "$BENCH_JAR" manifest start "$RUNS_DIR" recovery-delay 0 -- "$0" "$@")
    run_dir="$RUNS_DIR/$run_id"
    exec > >(tee -a "$run_dir/log.txt") 2>&1
    echo "Opened run $run_id over $# recovery runs"
    state_hypotheses
    java -jar "$BENCH_JAR" recovery-delay "$run_dir" "$@"
    java -jar "$BENCH_JAR" manifest finish "$run_dir"
    echo "Results in $run_dir"
}

main "$@"
