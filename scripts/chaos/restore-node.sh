#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."
source scripts/chaos/node.sh

if (( $# != 1 )); then
    echo "Usage: $0 <node>: start every process of the node again from its node.env (SPEC 8.3)" >&2
    exit "$NODE_WRONG_USAGE"
fi

on_node restore "$1" up -d
