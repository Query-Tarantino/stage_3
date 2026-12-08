#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."
source scripts/chaos/node.sh

if (( $# != 1 )); then
    echo "Usage: $0 <node>: docker pause of every container of the node at once (SPEC 8.3)" >&2
    exit "$NODE_WRONG_USAGE"
fi

on_node pause "$1" pause
