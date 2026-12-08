#!/usr/bin/env bash

readonly INVENTORY=cluster/inventory.env
readonly NODE_DIRECTORY='~/tarantino'
readonly NODE_ENV=node.env
readonly PROCESSES=(worker worker2 control mongo consul gateway)
readonly NODE_WRONG_USAGE=2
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

lab_defaults() {
    bash -c 'source cluster/lib.sh && export_lab_defaults && export -p' \
        | sed -nE 's/^declare -x (TARANTINO_(PUBLIC_URL|OPERATIONAL_URL|CONSUL|MONGO_URI)=)/export \1/p'
}

export_cluster_environment() {
    eval "$(lab_defaults)"
    export TARANTINO_WORKLOAD=workload
    export TARANTINO_PHASE_TIMEOUT_SECONDS=$PHASE_TIMEOUT_SECONDS
}
