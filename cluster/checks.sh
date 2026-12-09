#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."
source cluster/lib.sh

run_from_bench_image /app/checks.jar "$@"
