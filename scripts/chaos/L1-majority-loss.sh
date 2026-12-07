#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."

readonly SCENARIO=L1-majority-loss
readonly CONFIGURATION=W4
readonly STOPPED_NODES=(n2 n3)
readonly FAILURE_KIND=stop
readonly HOSTED="two workers, two of the three MongoDB members and Consul servers, a gateway and two control followers"
readonly WITHIN_TOLERANCE="no, a limit test"
readonly RUNS_PER_DESIGN=1

expected_behaviour() {
    case $1 in
        local) echo "MongoDB has no primary: every write stops, so ingestion, indexing and reconciliation stop and the operational routes answer 503. Search goes on from the state each instance has. While Consul has no quorum the gateway of n1 keeps its last upstreams, so at most one search fails every 10 s, when nginx tries the stopped instances again (SPEC 12.3). Everything resumes after the restore. No data loss" ;;
        grid) echo "As local for the writes. Partitions are lost as in F2-two-nodes, so every search fails with 503 from the loss until the restore and the rebuild. No data loss" ;;
    esac
}

expected_bounds() {
    local writes="no book changes state from about 10 s after failed_at, when the primary on n1 steps down without a majority, until the restore"
    case $1 in
        local) echo "$writes; requests_failed during the window at most 12 per nginx worker process, one every 10 s; the answers keep the index version they had at failed_at; integrity.json without data loss" ;;
        grid) echo "$writes; about one partition in six has its owner and its backup on n2 and n3, so every search fails from within 10 s of failed_at until the rebuild after the restore switches generation: unavailable_seconds at least 110, plus the rebuild; integrity.json without data loss" ;;
    esac
}

source scripts/chaos/lib.sh

run_scenario "$@"
