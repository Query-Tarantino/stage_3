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
readonly CONTROL_URL=http://localhost:7004/control
readonly WAIT_SECONDS=300
readonly POLL_SECONDS=2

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

wait_until() {
    local step=$1 deadline=$((SECONDS + WAIT_SECONDS))
    shift
    until "$@"; do
        if ((SECONDS >= deadline)); then
            fail "$step did not happen within $WAIT_SECONDS s"
        fi
        sleep "$POLL_SECONDS"
    done
}

start_mongo() {
    node_compose "$1" up --detach --wait --wait-timeout "$WAIT_SECONDS" mongo
}

start_consul() {
    node_compose "$1" up --detach consul
}

start_workers() {
    node_compose "$1" up --detach --wait --wait-timeout "$WAIT_SECONDS" "$(worker_services | paste -s -d ' ' -)"
}

start_control() {
    node_compose "$1" up --detach control
}

start_gateway() {
    node_compose "$1" up --detach gateway
}

consul_has_leader() {
    node_compose "${NODES[0]}" exec -T consul consul operator raft list-peers > /dev/null 2>&1
}

control_answer() {
    node_compose "${NODES[0]}" exec -T control curl -fsS "$CONTROL_URL/$1" 2> /dev/null
}

first_control_leads() {
    local status
    status=$(control_answer status) && [[ $status == *"\"leader\":\"control-${NODES[0]}\""* ]]
}

alive_workers() {
    local listing
    listing=$(control_answer workers) || return 1
    awk -v RS='"worker_id":' 'NR > 1 && /"alive":true/ { split($0, field, "\""); print field[2] }' <<< "$listing" | sort
}

expected_workers() {
    local node number
    for node in "${NODES[@]:0:WORKER_NODES}"; do
        for ((number = 1; number <= WORKERS_PER_NODE; number++)); do
            echo "$node-w$number"
        done
    done | sort
}

every_worker_alive() {
    local alive
    alive=$(alive_workers) && [[ $alive == "$(expected_workers)" ]]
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
    local servers=("${NODES[@]:0:SERVER_COUNT}") workers=("${NODES[@]:0:WORKER_NODES}")

    on_each_node write_node_environment "${NODES[@]}"
    write_deployment
    on_each_node start_mongo "${servers[@]}"
    node_compose "${NODES[0]}" exec -T mongo mongosh --quiet --file /etc/tarantino/mongo/init-replica-set.js
    on_each_node start_consul "${NODES[@]}"
    wait_until "A Consul leader" consul_has_leader
    start_control "${NODES[0]}"
    on_each_node start_workers "${workers[@]}"
    wait_until "control-${NODES[0]} taking the leadership" first_control_leads
    on_each_node start_control "${servers[@]:1}"
    on_each_node start_gateway "${NODES[@]:0:GATEWAY_COUNT}"
    wait_until "Every worker of $CONFIGURATION alive in GET /control/workers" every_worker_alive
    echo "$DESIGN $CONFIGURATION is deployed: $(alive_workers | tr '\n' ' ')"
}

main "$@"
