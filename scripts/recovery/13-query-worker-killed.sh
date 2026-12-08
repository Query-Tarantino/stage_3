#!/usr/bin/env bash
source "$(dirname "$0")/lib.sh"

readonly SECONDS_BEFORE_KILL=20

kill_a_worker_while_searching() {
    start_stack
    failed_at=$(utc_in "$SECONDS_BEFORE_KILL")
    open_run
    recover &
    local recovery=$!
    sleep "$SECONDS_BEFORE_KILL"
    docker kill "$(first_worker)"
    start_missing_workers
    wait "$recovery"
}

run_recovery kill_a_worker_while_searching
