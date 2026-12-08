#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."

readonly WRONG_USAGE=2
readonly RUNS_PER_ROW=5
readonly ROWS=(05-crawler-after-dequeue 06-indexer-after-dequeue)
readonly RUNS_DIR=benchmarks/runs
readonly STAGE_2_RUN=20261106-073911-recovery-delay-c1376c7

fail_usage() {
    echo "Usage: $0 <transactional|plain> [--dry-run]" >&2
    exit "$WRONG_USAGE"
}

state_hypotheses() {
    echo "Timing: scripts/recovery/recovery.env, TARANTINO_REQUEUE_SECONDS=10 and TARANTINO_RECONCILE_SECONDS=3, and TARANTINO_HAZELCAST_FAILURE_SECONDS at its default, 10"
    echo "Stage 2: run $STAGE_2_RUN, whose rows 04 and 05 are rows 05 and 06 here. Over every book claimed after the crash, the median reclaim_delay was 3.8 and 5.0 s with activemq-persistent, which requeued nothing, and 11.5 and 5.6 s with hazelcast, whose requeued books had a median requeue_delay of 11.8 and 11.7 s"
    echo "What the crash holds: in row 05 the messages the dead worker's download threads had taken, in row 06 those of its open batch, at most TARANTINO_INDEX_BATCH=5"
    case $1 in
        transactional)
            echo "H1: counted per run, as the runs where control requeues none of the books the crash left behind. Hazelcast rolls back the dead member's takes when it removes the member, which gave the messages back in 0.3 to 3 s in 11 of 16 two-member probes of the F3 common PR, one take each. Row 06 holds one take, the open batch, so at least 3 of its 5 runs; row 05 holds one take per busy download thread, up to TARANTINO_PARALLEL_DOWNLOADS=8, and every one must come back, so fewer, possibly none"
            echo "H2: in the other runs control requeues the messages the dead worker held, with requeue_delay 17 to 26 s as with plain, because Hazelcast 5.7 sends that rollback without waiting for it and in 5 of those 16 probes never gave the messages back"
            echo "H3: in row 06 the median reclaim_delay is under 5 s, as Stage 2's activemq-persistent; in row 05 only if most of its runs fall under H1, and otherwise near plain's. The p95 of both rows is that of plain, set by the runs of H2"
            echo "H4: bench recovery passes in every run: a message that comes back after control requeued its book is dropped by the claim, so no book is claimed twice"
            ;;
        plain)
            echo "H1: control requeues books in every run, with requeue_delay 17 to 26 s: the first pass after TARANTINO_REQUEUE_SECONDS from the book's enqueued_at finds it missing, and the leader requeues it on the first pass at least TARANTINO_REQUEUE_SECONDS after that one (SPEC 5.3 step 4), so twice 10 s plus up to two reconciliations of 3 s, less the up to 3 s between its enqueued_at and the crash"
            echo "H2: for the requeued books, reclaim_delay minus requeue_delay has a median under 1.5 s"
            echo "H3: for the books control requeued, the median reclaim_delay of each row is 7 to 16 s, about one TARANTINO_REQUEUE_SECONDS, above Stage 2's hazelcast, which took its messages the same way but requeued after one TARANTINO_REQUEUE_SECONDS instead of two; the books it did not requeue stay within 2 s of Stage 2's"
            echo "H4: bench recovery passes in every run"
            ;;
    esac
}

print_plan() {
    local take=$1 repetition row number=0
    state_hypotheses "$take"
    echo "Stack: docker-compose.dev.yml, design local, --scale worker=3 --scale control=2, scripts/recovery/recovery.env and TARANTINO_QUEUE_TAKE=$take, from a clean commit of dev"
    for (( repetition = 1; repetition <= RUNS_PER_ROW; repetition++ )); do
        for row in "${ROWS[@]}"; do
            number=$((number + 1))
            echo "Run $number: scripts/recovery/$row.sh, row ${row%%-*} of SPEC 8.2, repetition $repetition"
        done
    done
    echo "Then: scripts/bench/recovery-delay.sh over these $number runs and those of the other take, into recovery-delay.csv, with the median requeue_delay and reclaim_delay per row and take"
}

run_rows() {
    local take=$1 repetition row opened failures=0
    local -a run_dirs=()
    for (( repetition = 1; repetition <= RUNS_PER_ROW; repetition++ )); do
        for row in "${ROWS[@]}"; do
            opened=$(TARANTINO_QUEUE_TAKE=$take TARANTINO_INDEX_DESIGN=local "scripts/recovery/$row.sh" < /dev/null \
                | tee /dev/stderr | sed -n 's/^Opened run \([^ ]*\) .*/\1/p') || failures=$((failures + 1))
            if [[ -n $opened ]]; then
                run_dirs+=("$RUNS_DIR/$opened")
            fi
        done
    done
    echo "Runs of take $take, $failures of them failed bench recovery: ${run_dirs[*]}"
}

main() {
    if (( $# < 1 || $# > 2 )) || [[ $# == 2 && $2 != --dry-run ]]; then
        fail_usage
    fi
    case $1 in
        transactional | plain) print_plan "$1" ;;
        *) fail_usage ;;
    esac
    if (( $# == 1 )); then
        run_rows "$1"
    fi
}

main "$@"
