#!/usr/bin/env bash
set -euo pipefail

readonly CALLER_DIRECTORY=$PWD
cd "$(dirname "${BASH_SOURCE[0]}")/.."
source cluster/lib.sh

readonly WRONG_USAGE=2
readonly GATEWAY=gateway

fail_usage() {
    echo "Usage: $0 <run dir> [<trial>]: copies the logs of every process of every node into the run" >&2
    exit "$WRONG_USAGE"
}

collect_node() {
    local node=$1 process processes
    processes=$(node_compose "$node" --profile "'*'" ps --all --format "'{{.Service}}'")
    mkdir -p "$LOGS/$node" "$GATEWAY_LOGS"
    for process in $processes; do
        if [[ $process == "$GATEWAY" ]]; then
            node_compose "$node" logs --no-color --timestamps "$process" "| gzip" > "$GATEWAY_LOGS/$node.log.gz"
        else
            node_compose "$node" logs --no-color --timestamps "$process" > "$LOGS/$node/$process.log"
        fi
    done
}

main() {
    if [[ $# -lt 1 || $# -gt 2 ]]; then
        fail_usage
    fi
    local run trial=${2:+/$2}
    run=$(cd "$CALLER_DIRECTORY" && cd "$1" 2> /dev/null && pwd) || fail_usage
    readonly LOGS=$run/logs$trial GATEWAY_LOGS=$run/gateway$trial
    read_inventory
    local nodes
    read -r -a nodes <<< "$TARANTINO_NODES"
    on_each_node collect_node "${nodes[@]}"
}

main "$@"
