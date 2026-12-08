#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."
source scripts/chaos/node.sh

if (( $# != 2 )); then
    echo "Usage: $0 <node> <${PROCESSES[*]// /|}>: SIGKILL to one process of the node (SPEC 8.3)" >&2
    exit "$NODE_WRONG_USAGE"
fi
on_process kill "$1" "$2" kill -s SIGKILL
