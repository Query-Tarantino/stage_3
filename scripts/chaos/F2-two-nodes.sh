#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."

readonly SCENARIO=F2-two-nodes
readonly CONFIGURATION=W4
readonly STOPPED_NODES=(n3 n4)
readonly FAILURE_KIND=stop
readonly HOSTED="two workers, one MongoDB secondary, one Consul server and one control follower"
readonly WITHIN_TOLERANCE="no, a limit test"
readonly RUNS_PER_DESIGN=1

expected_behaviour() {
    case $1 in
        local) echo "No failed search: two instances keep the whole index. Books whose two copies were on n3 and n4 are inaccessible until the restore, so those of tranche 2 wait as DOCUMENT_UNAVAILABLE and are indexed after it. No data loss" ;;
        grid) echo "Partitions whose owner and backup were on n3 and n4 are lost, so every instance becomes degraded and every search fails with 503 until the restore and the rebuild of SPEC 11.3 switch generation. No acknowledged document and no state is lost: the index is rebuilt from the documents" ;;
    esac
}

expected_bounds() {
    case $1 in
        local) echo "requests_failed and requests_timeout 0 in every period; about one book in six has both copies on n3 and n4, one of the six pairs of four nodes, so those of tranche 2 wait the 120 s of TARANTINO_FAULT_SECONDS and are PUBLISHED after the restore; integrity.json lists them inaccessible during the window and nothing as data loss" ;;
        grid) echo "about one partition in six has its owner and its backup on n3 and n4, so every search fails from within 10 s of failed_at, Hazelcast's failure detection, until the rebuild after the restore switches generation: unavailable_seconds at least 110, plus the rebuild; integrity.json without data loss" ;;
    esac
}

source scripts/chaos/lib.sh

run_scenario "$@"
