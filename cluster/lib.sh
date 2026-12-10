#!/usr/bin/env bash

readonly GIT_IMAGE=alpine/git:v2.56.1
readonly IMAGE_PREFIX=querytarantino/
readonly BENCH_IMAGE=${IMAGE_PREFIX}tarantino-bench
readonly CORPUS_IMAGE=${IMAGE_PREFIX}tarantino-corpus
readonly CORPUS_CHECKSUMS=workload/corpus.sha256
readonly CORPUS_TAG_LENGTH=12
readonly NODE_DIRECTORY=tarantino
readonly NODE_CLONE=stage_3
readonly NODE_ENV=node.env
readonly SESSION_ENV_FILE=$HOME/$NODE_DIRECTORY/session.env
readonly INVENTORY=cluster/inventory.env
readonly RESOURCES=cluster/resources.env
readonly TIMING=cluster/timing.env
readonly DEPLOYMENT=cluster/deployment.env
readonly SERVER_COUNT=3
readonly MONGO_PORT=27017
readonly OPERATIONS_PORT=8081
readonly CONSUL_HTTP_PORT=8500
readonly DEFAULT_PUBLIC_PORT=80

read_inventory() {
    local caller_user=${TARANTINO_SSH_USER:-}
    source "$INVENTORY"
    TARANTINO_SSH_USER=${caller_user:-${TARANTINO_SSH_USER:-}}
}

node_address() {
    local variable="TARANTINO_ADDRESS_$1"
    echo "${!variable}"
}

ssh_destination() {
    echo "${TARANTINO_SSH_USER:+$TARANTINO_SSH_USER@}$1"
}

on_node() {
    local node=$1
    shift
    ssh -o BatchMode=yes "$(ssh_destination "$(node_address "$node")")" "$@"
}

corpus_books() {
    grep -c '[0-9]' "$CORPUS_CHECKSUMS"
}

corpus_image() {
    echo "$CORPUS_IMAGE:$(sha256sum "$CORPUS_CHECKSUMS" | cut -c1-"$CORPUS_TAG_LENGTH")"
}

addresses() {
    local node
    for node in "$@"; do
        node_address "$node"
    done
}

with_port() {
    sed "s/\$/:$1/" | paste -s -d , -
}

mongo_uri() {
    echo "mongodb://$(addresses "$@" | with_port "$MONGO_PORT")/tarantino?replicaSet=tarantino-rs&w=majority&readPreference=primary"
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

run_git() {
    local repository=$1
    shift
    if command -v git >/dev/null; then
        git -C "$repository" "$@"
    else
        docker run --rm --user "$(id -u):$(id -g)" --volume "$repository:/git" "$GIT_IMAGE" \
            -c safe.directory=/git "$@"
    fi
}

repository_commit() {
    run_git "$1" rev-parse HEAD
}

file_value() {
    sed -n "s/^$2=//p" "$1"
}

export_if_unset() {
    if [[ -z ${!1+set} ]]; then
        export "$1=$2"
    fi
}

export_unset_from() {
    local key value
    while IFS='=' read -r key value; do
        if [[ $key == TARANTINO_* ]]; then
            export_if_unset "$key" "$value"
        fi
    done < "$1"
}

export_lab_defaults() {
    local nodes first file files=() port=
    if [[ -f $DEPLOYMENT ]]; then
        files=("$DEPLOYMENT" "cluster/designs/$(file_value "$DEPLOYMENT" DESIGN).env")
    fi
    for file in "${files[@]}" "$TIMING"; do
        export_unset_from "$file"
    done
    if [[ ! -f $INVENTORY ]]; then
        return
    fi
    read_inventory
    read -r -a nodes <<< "$TARANTINO_NODES"
    first=$(node_address "${nodes[0]}")
    if [[ -f $RESOURCES ]]; then
        port=$(file_value "$RESOURCES" TARANTINO_PUBLIC_PORT)
    fi
    export_if_unset TARANTINO_PUBLIC_URL "http://$first:${port:-$DEFAULT_PUBLIC_PORT}"
    export_if_unset TARANTINO_OPERATIONAL_URL "http://$first:$OPERATIONS_PORT"
    export_if_unset TARANTINO_CONSUL "http://$first:$CONSUL_HTTP_PORT"
    export_if_unset TARANTINO_MONGO_URI "$(mongo_uri "${nodes[@]:0:SERVER_COUNT}")"
}

run_from_bench_image() {
    local jar=$1 variable
    shift
    export_lab_defaults
    local arguments=(run --rm --pull never --network host
        --user "$(id -u):$(id -g)"
        --volume /etc/passwd:/etc/passwd:ro
        --volume /etc/group:/etc/group:ro
        --volume "$HOME/.ssh:$HOME/.ssh:ro"
        --volume "$PWD:/repo")
    if [[ -f $SESSION_ENV_FILE ]]; then
        arguments+=(--volume "$SESSION_ENV_FILE:$SESSION_ENV_FILE:ro")
    fi
    for variable in $(compgen -e); do
        if [[ $variable == TARANTINO_* ]]; then
            arguments+=(--env "$variable")
        fi
    done
    arguments+=(--entrypoint java "$BENCH_IMAGE:$(repository_commit "$PWD")" -jar "$jar")
    exec docker "${arguments[@]}" "$@"
}
