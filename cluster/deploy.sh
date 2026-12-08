#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."
source cluster/lib.sh

readonly WRONG_USAGE=2
readonly RESOURCES=cluster/resources.env
readonly TIMING=cluster/timing.env
readonly DEPLOYMENT=cluster/deployment.env
readonly VARIANTS=(TARANTINO_CANDIDATES TARANTINO_INDEX_BATCH TARANTINO_GRID_BACKUPS TARANTINO_DOCUMENT_REPLICAS
    TARANTINO_ROUTING TARANTINO_GATEWAY_RETRY)
readonly SERVER_COUNT=3
readonly GATEWAY_COUNT=2
readonly SECOND_WORKER_NODES=2
readonly MONGO_PORT=27017
readonly HAZELCAST_PORT=5701
readonly SECOND_HAZELCAST_PORT=5702

declare -A SHARED PROFILES

fail_usage() {
    echo "Usage: $0 <design> <configuration>: a file of cluster/designs/ and one of cluster/configurations/" >&2
    exit "$WRONG_USAGE"
}

fail() {
    echo "$1" >&2
    exit 1
}

configuration_value() {
    sed -n "s/^$1=//p" "cluster/configurations/$CONFIGURATION.env"
}

joined() {
    local IFS=,
    echo "$*"
}

read_into_shared() {
    local key value
    while IFS='=' read -r key value; do
        if [[ -n $key && $key != \#* ]]; then
            SHARED[$key]=$value
        fi
    done < "$1"
}

read_variants() {
    local variant
    for variant in "${VARIANTS[@]}"; do
        if [[ -n ${!variant+set} ]]; then
            SHARED[$variant]=${!variant}
        fi
    done
}

worker_services() {
    local number
    echo worker
    for ((number = 2; number <= WORKERS_PER_NODE; number++)); do
        echo "worker$number"
    done
}

plan_profiles() {
    local index node profiles services
    mapfile -t services < <(worker_services)
    for index in "${!NODES[@]}"; do
        node=${NODES[index]}
        if ((index < SERVER_COUNT)); then
            profiles=(mongo consul-server control)
        else
            profiles=(consul-client)
        fi
        if ((index < GATEWAY_COUNT)); then
            profiles+=(gateway)
        fi
        if ((index < WORKER_NODES)); then
            profiles+=("${services[@]}")
        fi
        PROFILES[$node]=$(joined "${profiles[@]}")
    done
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

plan_shared() {
    local servers=("${NODES[@]:0:SERVER_COUNT}") first second
    first=$(addresses "${NODES[@]}" | with_port "$HAZELCAST_PORT")
    second=$(addresses "${NODES[@]:0:SECOND_WORKER_NODES}" | with_port "$SECOND_HAZELCAST_PORT")
    SHARED[COMPOSE_FILE]=stage_3/cluster/compose.node.yml
    SHARED[COMPOSE_PROJECT_NAME]=tarantino
    SHARED[IMAGE_TAG]=$(repository_commit "$PWD")
    SHARED[TARANTINO_HAZELCAST]=$first,$second
    SHARED[TARANTINO_MONGO_URI]="mongodb://$(addresses "${servers[@]}" | with_port "$MONGO_PORT")/tarantino?replicaSet=tarantino-rs&w=majority&readPreference=primary"
    SHARED[CONSUL_JOIN]=$(addresses "${servers[@]}" | paste -s -d , -)
}

node_environment() {
    local node=$1 key role=client
    if [[ ${PROFILES[$node]} == *consul-server* ]]; then
        role=server
    fi
    for key in $(printf '%s\n' "${!SHARED[@]}" | sort); do
        echo "$key=${SHARED[$key]}"
    done
    echo "COMPOSE_PROFILES=${PROFILES[$node]}"
    echo "TARANTINO_NODE=$node"
    echo "TARANTINO_ADVERTISE_HOST=$(node_address "$node")"
    echo "CONSUL_ROLE=$role"
}

write_node_environment() {
    node_environment "$1" | on_node "$1" "mkdir -p $NODE_DIRECTORY && cat > $NODE_DIRECTORY/$NODE_ENV"
}

write_deployment() {
    local variant
    {
        echo "DESIGN=$DESIGN"
        echo "CONFIGURATION=$CONFIGURATION"
        for variant in "${VARIANTS[@]}"; do
            if [[ -n ${!variant+set} ]]; then
                echo "$variant=${!variant}"
            fi
        done
    } > "$DEPLOYMENT"
}

main() {
    if [[ $# -ne 2 || ! -f cluster/designs/$1.env || ! -f cluster/configurations/$2.env ]]; then
        fail_usage
    fi
    [[ -f $RESOURCES ]] || fail "No $RESOURCES: F0 writes it once for every session"
    readonly DESIGN=$1 CONFIGURATION=$2
    WORKER_NODES=$(configuration_value TARANTINO_WORKER_NODES)
    WORKERS_PER_NODE=$(configuration_value TARANTINO_WORKERS_PER_NODE)
    readonly WORKER_NODES WORKERS_PER_NODE
    read_inventory
    read -r -a NODES <<< "$TARANTINO_NODES"
    if ((${#NODES[@]} < SERVER_COUNT || ${#NODES[@]} < WORKER_NODES)); then
        fail "$CONFIGURATION needs $SERVER_COUNT nodes and one per worker node; the inventory has ${#NODES[@]}"
    fi
    read_into_shared "$RESOURCES"
    read_into_shared "$TIMING"
    read_into_shared "cluster/designs/$DESIGN.env"
    read_variants
    plan_profiles
    plan_shared

    on_each_node write_node_environment "${NODES[@]}"
    write_deployment
}

main "$@"
