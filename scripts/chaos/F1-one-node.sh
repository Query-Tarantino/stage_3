#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."

readonly SCENARIO=F1-one-node
readonly CONFIGURATION=W4
readonly STOPPED_NODES=(n3)
readonly FAILURE_KIND=stop
readonly HOSTED="a worker, a MongoDB secondary, a Consul server and a control follower"
readonly WITHIN_TOLERANCE=yes
readonly RUNS_PER_DESIGN=3

expected_behaviour() {
    case $1 in
        local) echo "No failed search: a search sent to n3-w1 is refused at once and retried by the gateway on another instance, until Consul takes n3-w1 out of query_ready when its gossip marks n3 failed (SPEC 12.1), plus one render. The books and the batch n3-w1 held are taken over within TARANTINO_LEASE_SECONDS + TARANTINO_RECONCILE_SECONDS, and the messages it had taken and not claimed are back in their queues once Hazelcast removes its member. Every book with a copy on n3 still has another, and gets a new one after TARANTINO_REPAIR_SECONDS. No data loss" ;;
        grid) echo "Searches with a term owned by n3-w1 fail with 503 until Hazelcast removes the member and promotes its backups, within TARANTINO_HAZELCAST_FAILURE_SECONDS + TARANTINO_PEER_TIMEOUT_SECONDS; then the partitions migrate while searches go on. Ingestion, indexing and documents as in local. No data loss" ;;
    esac
}

expected_bounds() {
    local work="takeover_seconds at most 20, 15 of lease and 5 of reconciliation; under_replicated back to 0 within 70 s of failed_at, before the restore: the repair starts 30 s after n3's last heartbeat and asks for at most 200 copies per 5 s reconciliation, and about half the books have a copy on n3. That bound assumes the copies keep that pace, which depends on the lab network and on how many copies step 8 runs at once; F4 checks it against the session's lab-network run and the rehearsal, and changes it, if needed, through a SPEC PR before any official run; integrity.json without data loss"
    case $1 in
        local) echo "requests_failed, requests_timeout and unavailable_seconds 0 in every period, so no observed interruption; detection_seconds 4 to 25 s plus one render: Consul's gossip marks n3 failed 4 to 24 s after its first failed probe, which comes within 1 s; $work" ;;
        grid) echo "the failed requests all within 15 s of failed_at, 10 of Hazelcast's failure detection and 5 of peer timeout, so longest_outage_seconds at most 15 and requests_failed 0 after the restore; $work" ;;
    esac
}

source scripts/chaos/lib.sh

run_scenario "$@"
