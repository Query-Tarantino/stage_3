#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."
source scripts/chaos/node.sh

if (( $# != 2 )); then
    echo "Usage: $0 <node> <${PROCESSES[*]// /|}>: start one process of the node from its node.env (SPEC 8.3)" >&2
    exit "$NODE_WRONG_USAGE"
fi
on_process start "$1" "$2" up -d --no-deps
