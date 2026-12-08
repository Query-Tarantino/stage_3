#!/usr/bin/env bash
source "$(dirname "$0")/lib.sh"

readonly MONGO_DOWN_SECONDS=10

stop_mongo_while_it_seeds() {
    seed_mirror
    start_stack
    bench wait QUEUED
    failed_at=$(utc_now)
    "${COMPOSE[@]}" stop mongo
    sleep "$MONGO_DOWN_SECONDS"
    "${COMPOSE[@]}" start mongo
    open_run
    recover
}

run_recovery stop_mongo_while_it_seeds
