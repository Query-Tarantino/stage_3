#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."

readonly SCENARIO=F1p-one-node-paused
readonly CONFIGURATION=W4
readonly STOPPED_NODES=(n3)
readonly FAILURE_KIND=pause
readonly HOSTED="a worker, a MongoDB secondary, a Consul server and a control follower"
readonly WITHIN_TOLERANCE=yes
readonly RUNS_PER_DESIGN=1

expected_behaviour() {
    case $1 in
        local) echo "As F1-one-node, except for the searches sent to n3-w1 before Consul marks n3 failed: n3 accepts their connections and never answers, so the gateway retries each one only after proxy_read_timeout, 5 s, when the load's 2 s client has given up, and then skips n3-w1 for 10 s. Those searches are timeouts, at most one every 10 s per nginx worker process. When n3 resumes, its Hazelcast member, removed after TARANTINO_HAZELCAST_FAILURE_SECONDS, joins again, and its worker finds its leases expired: its renewals and conditional writes fail on claim_id, and it drops those jobs and goes on without a restart, as in row 10 of SPEC 8.2. No data loss" ;;
        grid) echo "As local for the gateway and the work. Besides, until Hazelcast removes n3-w1's member, after TARANTINO_HAZELCAST_FAILURE_SECONDS, a search with a term it owns waits TARANTINO_PEER_TIMEOUT_SECONDS for its task and is a timeout of the load; then the backups are promoted and searches go on. When n3 resumes, its member joins again and partitions migrate to it; no entry it brings back is read unless its batch is in the index state (SPEC 11.3). No data loss" ;;
    esac
}

expected_bounds() {
    local gateway="requests_failed 0; requests_timeout at most 3 per nginx worker process from n3-w1, one every 10 s for the 4 to 24 s until Consul marks n3 failed; takeover_seconds at most 20; integrity.json without data loss"
    case $1 in
        local) echo "$gateway" ;;
        grid) echo "$gateway; besides, the timeouts of searches with a term owned by n3-w1 all within 10 s of failed_at, Hazelcast's failure detection" ;;
    esac
}

source scripts/chaos/lib.sh

run_scenario "$@"
