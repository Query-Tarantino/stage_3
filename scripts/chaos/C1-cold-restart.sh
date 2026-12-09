#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."

readonly SCENARIO=C1-cold-restart
readonly CONFIGURATION=W4
readonly STOPPED_NODES=(n1 n2 n3 n4)
readonly FAILURE_KIND=stop
readonly HOSTED="every process of the cluster: four workers, the replica set, the Consul servers, both gateways and the three control"
readonly WITHIN_TOLERANCE="no, a limit test"
readonly RUNS_PER_DESIGN=1

expected_behaviour() {
    local outage="No service from failed_at until the cluster is back: the gateway of n1, where the load goes, stops too, so every request fails with a connection error. At the restore every process starts again from its own disk at once, in no order: the workers and control retry their startup until MongoDB and Consul answer, MongoDB elects a primary, and one control takes the leader lease, which expired during the window"
    local work="The books and batches in flight are taken over at the new leader's first reconciliation, since their leases expired during the window, and tranche 2 completes. Every acknowledged write was a journaled majority write and every document was renamed into place, and the nodes' operating systems keep running, so no data is lost; a power cut, which also loses what the page cache had not written, is not tested"
    case $1 in
        local) echo "$outage. Each worker with the role query loads the whole published index from MongoDB before it is ready, and searches return with the first ready instance plus one render. $work" ;;
        grid) echo "$outage. The maps come back empty: at the first refresh with the cluster safe, each member finds metadata-g<n> with fewer entries than the published books, marks the index degraded and answers 503; the control leader opens a rebuild, the indexers read every document again into the next generation, and searches return when it is switched in. The outage is the window plus that rebuild. $work" ;;
    esac
}

expected_bounds() {
    local after="recovered_at within TARANTINO_PHASE_TIMEOUT_SECONDS of restored_at; integrity.json without data loss"
    case $1 in
        local) echo "requests_ok 0 from failed_at to restored_at; the first 200 within 120 s of restored_at, which covers MongoDB's election, the startup retries, the leader lease and the load of the index; $after" ;;
        grid) echo "requests_ok 0 from failed_at until the rebuild is switched in; the first 200 within 120 s of restored_at plus the rebuild of every published book at the W4 indexing rate of design grid that design-comparison measures; $after" ;;
    esac
}

source scripts/chaos/lib.sh

run_scenario "$@"
