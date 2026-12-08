#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."
source cluster/lib.sh

readonly WRONG_USAGE=2
readonly DEPLOYMENT=cluster/deployment.env

tear_down() {
    on_node "$1" "if [ -f $NODE_DIRECTORY/$NODE_ENV ]; then $(compose_command --profile "'*'" down --volumes --remove-orphans); fi"
}

main() {
    if [[ $# -ne 0 ]]; then
        echo "Usage: $0: stops every process of every node and deletes its data, but not the mirror or the images" >&2
        exit "$WRONG_USAGE"
    fi
    read_inventory
    local nodes
    read -r -a nodes <<< "$TARANTINO_NODES"
    on_each_node tear_down "${nodes[@]}"
    rm -f "$DEPLOYMENT"
}

main "$@"
