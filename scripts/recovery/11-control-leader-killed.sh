#!/usr/bin/env bash
source "$(dirname "$0")/lib.sh"

readonly TAKEOVER_TIMEOUT_SECONDS=60

control_leader() {
    "${COMPOSE[@]}" exec -T mongo mongosh --quiet tarantino \
        --eval 'print(db.cluster_state.findOne({_id: "control-leader"}).holder.replace(/^control-/, ""))' < /dev/null
}

await_another_leader() {
    local killed=$1 deadline=$((SECONDS + TAKEOVER_TIMEOUT_SECONDS))
    while (( SECONDS < deadline )); do
        [[ $(control_leader) != "$killed" ]] && return 0
        sleep 1
    done
    echo "No other control instance took the leadership within $TAKEOVER_TIMEOUT_SECONDS s" >&2
    return 1
}

kill_the_control_leader() {
    local leader
    seed_mirror
    start_stack
    bench wait QUEUED
    leader=$(control_leader)
    failed_at=$(utc_now)
    docker kill "$leader"
    await_another_leader "$leader"
    docker start "$leader"
    open_run
    recover
}

run_recovery kill_the_control_leader
