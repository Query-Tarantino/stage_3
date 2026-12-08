#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."
source cluster/lib.sh

readonly WRONG_USAGE=2
readonly SERVER_COUNT=3
readonly CONTROL_WORKERS=http://localhost:7004/control/workers
readonly MEMBER_LINES=64
readonly UNREACHABLE='  no answer'

print_containers() {
    echo "== $1 ($(node_address "$1"))"
    node_compose "$1" --profile "'*'" ps --all --format "'{{.Service}}\t{{.Status}}'" 2> /dev/null | sed 's/^/  /' \
        || echo "$UNREACHABLE"
}

first_answer() {
    local node answer
    for node in "${NODES[@]:0:$1}"; do
        if answer=$(node_compose "$node" "${@:2}" 2> /dev/null) && [[ -n $answer ]]; then
            echo "$answer"
            return
        fi
    done
    echo "$UNREACHABLE"
}

hazelcast_members() {
    first_answer "${#NODES[@]}" logs --no-color --no-log-prefix worker "| grep -A $MEMBER_LINES 'Members {size'" \
        | awk '/Members \{size/ { block = "" } { block = block $0 ORS } /^\]/ { last = block } END { printf "%s", last }'
}

replica_set() {
    first_answer "$SERVER_COUNT" exec -T mongo mongosh --quiet \
        --eval "'rs.status().members.forEach(member => print(member.name, member.stateStr))'"
}

consul_members() {
    first_answer "${#NODES[@]}" exec -T consul consul members
}

worker_registry() {
    first_answer "$SERVER_COUNT" exec -T control curl -fsS "$CONTROL_WORKERS" | awk -v RS='"worker_id":' '
        function field(text, name) {
            if (!match(text, "\"" name "\":(\"[^\"]*\"|\\[[^]]*\\]|true|false)")) {
                return "?"
            }
            text = substr(text, RSTART + length(name) + 3, RLENGTH - length(name) - 3)
            gsub(/["\[\]]/, "", text)
            return text
        }
        NR == 1 && !/^\{/ { print }
        NR > 1 {
            split($0, id, "\"")
            printf "  %s on %s, alive %s, roles %s\n", id[2], field($0, "node"), field($0, "alive"), field($0, "roles_active")
        }'
}

main() {
    if [[ $# -ne 0 ]]; then
        echo "Usage: $0: prints the processes of every node, the Hazelcast, MongoDB and Consul members and the workers" >&2
        exit "$WRONG_USAGE"
    fi
    read_inventory
    read -r -a NODES <<< "$TARANTINO_NODES"
    local node
    for node in "${NODES[@]}"; do
        print_containers "$node"
    done
    echo "== Hazelcast"
    hazelcast_members | sed 's/^\t*/  /'
    echo "== MongoDB replica set"
    replica_set | sed 's/^/  /'
    echo "== Consul"
    consul_members | sed 's/^/  /'
    echo "== Workers"
    worker_registry
}

main "$@"
