#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."
source scripts/chaos/node.sh

if (( $# != 1 )); then
    echo "Usage: $0 <node>: SIGKILL to every container of the node's Compose project at once (SPEC 8.3)" >&2
    exit "$NODE_WRONG_USAGE"
fi

on_node kill "$1" kill -s SIGKILL
