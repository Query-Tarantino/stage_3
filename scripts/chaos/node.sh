#!/usr/bin/env bash

readonly INVENTORY=cluster/inventory.env
readonly NODE_DIRECTORY='~/tarantino'
readonly NODE_ENV=node.env
readonly PROCESSES=(worker worker2 control mongo consul gateway)
readonly NODE_WRONG_USAGE=2
readonly RESOURCES=cluster/resources.env
readonly LOAD_NODE=n1
readonly OPERATIONS_PORT=8081
readonly DEFAULT_PUBLIC_PORT=80
readonly MONGO_NODES=(n1 n2 n3)
readonly MONGO_PORT=27017
readonly REPLICA_SET=tarantino-rs
readonly PHASE_TIMEOUT_SECONDS=${TARANTINO_PHASE_TIMEOUT_SECONDS:-1800}

inventory_value() {
    local name=$1
    sed -n "s/^${name}=//p" "$INVENTORY" | tail -n 1 | tr -d '"'"'"
}

ssh_destination() {
    local node=$1 address user
    address=$(inventory_value "TARANTINO_ADDRESS_${node}")
    if [[ -z $address ]]; then
        echo "$node is not a node of $INVENTORY" >&2
        exit "$NODE_WRONG_USAGE"
    fi
    user=${TARANTINO_SSH_USER:-$(inventory_value TARANTINO_SSH_USER)}
    user=${user:-$(id -un)}
    echo "${user}@${address}"
}

instant() {
    date -u +%Y-%m-%dT%H:%M:%S.%3NZ
}

require_inventory() {
    if [[ ! -f $INVENTORY ]]; then
        echo "No $INVENTORY: start the session with cluster/session.sh start first" >&2
        exit "$NODE_WRONG_USAGE"
    fi
}

require_process() {
    local process=$1 known
    for known in "${PROCESSES[@]}"; do
        [[ $process == "$known" ]] && return 0
    done
    echo "Unknown process $process: one of ${PROCESSES[*]}" >&2
    exit "$NODE_WRONG_USAGE"
}

node_compose() {
    local node=$1
    shift
    ssh -n -o BatchMode=yes "$(ssh_destination "$node")" "cd $NODE_DIRECTORY && docker compose --env-file $NODE_ENV $*"
}

on_node() {
    local verb=$1 node=$2
    shift 2
    require_inventory
    ssh_destination "$node" > /dev/null
    echo "$verb $node at $(instant)"
    node_compose "$node" "$@"
}

on_process() {
    local verb=$1 node=$2 process=$3
    shift 3
    require_inventory
    require_process "$process"
    ssh_destination "$node" > /dev/null
    echo "$verb $process on $node at $(instant)"
    node_compose "$node" "$@" "$process"
}

resource_value() {
    [[ -f $RESOURCES ]] || return 0
    sed -n "s/^${1}=//p" "$RESOURCES" | tail -n 1 | tr -d '"'"'\r"
}

mongo_members() {
    local node members=()
    for node in "${MONGO_NODES[@]}"; do
        members+=("$(inventory_value "TARANTINO_ADDRESS_${node}"):$MONGO_PORT")
    done
    local IFS=,
    echo "${members[*]}"
}

export_cluster_environment() {
    local load_address public_port
    load_address=$(inventory_value "TARANTINO_ADDRESS_${LOAD_NODE}")
    public_port=$(resource_value TARANTINO_PUBLIC_PORT)
    export TARANTINO_PUBLIC_URL="http://$load_address:${public_port:-$DEFAULT_PUBLIC_PORT}"
    export TARANTINO_OPERATIONAL_URL="http://$load_address:$OPERATIONS_PORT"
    export TARANTINO_MONGO_URI="mongodb://$(mongo_members)/?replicaSet=$REPLICA_SET&w=majority"
    export TARANTINO_WORKLOAD=workload
    export TARANTINO_PHASE_TIMEOUT_SECONDS=$PHASE_TIMEOUT_SECONDS
}
