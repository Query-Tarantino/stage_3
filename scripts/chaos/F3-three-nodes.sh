#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."

readonly SCENARIO=F3-three-nodes
readonly CONFIGURATION=W6
readonly STOPPED_NODES=(n4 n5 n6)
readonly FAILURE_KIND=stop
readonly HOSTED="three workers and nothing else; it runs only in a session with six nodes and the operator machine"
readonly WITHIN_TOLERANCE="no, a limit test"
readonly RUNS_PER_DESIGN=2

expected_behaviour() {
    case $1 in
        local) echo "As F2-two-nodes, with three instances left" ;;
        grid) echo "As F2-two-nodes" ;;
    esac
}

expected_bounds() {
    case $1 in
        local) echo "requests_failed and requests_timeout 0 in every period; about one book in five has both copies on n4 to n6, three of the fifteen pairs of six nodes, so those of tranche 2 wait the 120 s of TARANTINO_FAULT_SECONDS and are PUBLISHED after the restore; integrity.json lists them inaccessible during the window and nothing as data loss" ;;
        grid) echo "about one partition in five has its owner and its backup on n4 to n6, so every search fails from within 10 s of failed_at until the rebuild after the restore switches generation: unavailable_seconds at least 110, plus the rebuild; integrity.json without data loss" ;;
    esac
}

source scripts/chaos/lib.sh

run_scenario "$@"
