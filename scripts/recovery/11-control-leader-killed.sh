#!/usr/bin/env bash
source "$(dirname "$0")/lib.sh"

control_leader() {
    "${COMPOSE[@]}" exec -T mongo mongosh --quiet tarantino \
        --eval 'print(db.cluster_state.findOne({_id: "control-leader"}).holder.replace(/^control-/, ""))' < /dev/null
}

kill_the_control_leader() {
    local leader
    seed_mirror
    start_stack
    bench wait QUEUED
    leader=$(control_leader)
    failed_at=$(utc_now)
    docker kill "$leader"
    docker start "$leader"
    open_run
    recover
}

run_recovery kill_the_control_leader
