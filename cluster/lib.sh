#!/usr/bin/env bash

readonly GIT_IMAGE=alpine/git:v2.56.1
readonly IMAGE_PREFIX=querytarantino/
readonly BENCH_IMAGE=${IMAGE_PREFIX}tarantino-bench
readonly NODE_DIRECTORY=tarantino
readonly NODE_ENV=node.env

read_inventory() {
    source cluster/inventory.env
}

node_address() {
    local variable="TARANTINO_ADDRESS_$1"
    echo "${!variable}"
}

on_node() {
    local node=$1
    shift
    ssh -o BatchMode=yes "$(node_address "$node")" "$@"
}

compose_command() {
    echo "cd $NODE_DIRECTORY && docker compose --env-file $NODE_ENV $*"
}

node_compose() {
    local node=$1
    shift
    on_node "$node" "$(compose_command "$@")"
}

on_each_node() {
    local command=$1 node failed=0 runs=()
    shift
    for node in "$@"; do
        "$command" "$node" &
        runs+=("$node:$!")
    done
    for node in "${runs[@]}"; do
        if ! wait "${node#*:}"; then
            echo "$command failed on ${node%%:*}" >&2
            failed=1
        fi
    done
    return "$failed"
}

repository_commit() {
    local repository=$1
    if command -v git >/dev/null; then
        git -C "$repository" rev-parse HEAD
    else
        docker run --rm --user "$(id -u):$(id -g)" --volume "$repository:/git" "$GIT_IMAGE" \
            -c safe.directory=/git rev-parse HEAD
    fi
}

run_from_bench_image() {
    local jar=$1 variable
    shift
    local arguments=(run --rm --pull never --network host
        --user "$(id -u):$(id -g)"
        --volume /etc/passwd:/etc/passwd:ro
        --volume /etc/group:/etc/group:ro
        --volume "$HOME/.ssh:$HOME/.ssh:ro"
        --volume "$PWD:/repo")
    for variable in $(compgen -e); do
        if [[ $variable == TARANTINO_* ]]; then
            arguments+=(--env "$variable")
        fi
    done
    arguments+=(--entrypoint java "$BENCH_IMAGE:$(repository_commit "$PWD")" -jar "$jar")
    exec docker "${arguments[@]}" "$@"
}
