#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."

readonly SCENARIO=P1-worker-process
readonly CONFIGURATION=W4
readonly STOPPED_NODES=(n3)
readonly STOPPED_PROCESS=worker
readonly FAILURE_KIND=process
readonly HOSTED="its worker only: n3's MongoDB secondary, Consul server and control follower keep running"
readonly WITHIN_TOLERANCE=yes
readonly RUNS_PER_DESIGN=1

expected_behaviour() {
    local work="The books and the batch n3-w1 held, its crawler's downloads and its indexer's open batch, are taken over within TARANTINO_LEASE_SECONDS + TARANTINO_RECONCILE_SECONDS, and the messages it had taken and not claimed are back in their queues once Hazelcast removes its member. No MongoDB or Consul election happens. n3's documents stay on its disk, but no worker serves them, so they count as missing copies and get new ones after TARANTINO_REPAIR_SECONDS. After the restore n3-w1 registers again, is ready and claims work. No data loss"
    case $1 in
        local) echo "No failed search: a search sent to n3-w1 is refused at once and retried by the gateway on another instance, until n3's own Consul agent, still running, finds n3-w1's check critical within TARANTINO_CHECK_SECONDS and its 1 s timeout, plus one render: sooner than in F1-one-node, where gossip has to mark the whole node failed. $work" ;;
        grid) echo "Searches as in F1-one-node in design grid, since Hazelcast removes the member the same way whether its node is up or not. $work" ;;
    esac
}

expected_bounds() {
    local work="takeover_seconds at most 20, 15 of lease and 5 of reconciliation; under_replicated back to 0 within 70 s of failed_at, before the restore, as in F1-one-node; integrity.json without data loss"
    case $1 in
        local) echo "requests_failed, requests_timeout and unavailable_seconds 0 in every period, so no observed interruption; detection_seconds at most 3 s plus one render: one check period of 2 s and its 1 s timeout; $work" ;;
        grid) echo "the failed requests all within 15 s of failed_at, 10 of Hazelcast's failure detection and 5 of peer timeout, so longest_outage_seconds at most 15 and requests_failed 0 after the restore; $work" ;;
    esac
}

source scripts/chaos/lib.sh

run_scenario "$@"
