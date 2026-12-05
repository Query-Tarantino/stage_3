#!/usr/bin/env bash

readonly WRONG_USAGE=2

fail_usage() {
    echo "Usage: $0 <local|grid> --dry-run" >&2
    exit "$WRONG_USAGE"
}

print_scenario_row() {
    echo "Scenario: $SCENARIO at $CONFIGURATION; stops ${STOPPED_NODES[*]} at the same instant, failure kind $FAILURE_KIND; they host $HOSTED; within the declared tolerance: $WITHIN_TOLERANCE; runs per design: $RUNS_PER_DESIGN"
}

fault_commands() {
    local node verb=$1
    for node in "${STOPPED_NODES[@]}"; do
        printf 'scripts/chaos/%s-node.sh %s; ' "$verb" "$node"
    done
}

print_steps() {
    local design=$1 fault restore
    if [[ $FAILURE_KIND == pause ]]; then
        fault=$(fault_commands pause)
        restore=$(fault_commands resume)
    else
        fault=$(fault_commands kill)
        restore=$(fault_commands restore)
    fi
    echo "Step 1: cluster/teardown.sh, cluster/deploy.sh $design $CONFIGURATION with TARANTINO_CANDIDATES=tranche1_ids.txt; wait for the 2,000 books PUBLISHED and every worker ready on one index version; checks equivalence workload/expected/tranche1-queries.json and bench integrity, or the run stops and does not count"
    echo "Step 2: bench fault-load, TARANTINO_FAULT_RATE requests per second in an open loop to the gateway of n1, one in five a probe of workload/expected/probes.json"
    echo "Step 3: POST /ingest/{book_id} for the 800 books of workload/tranche2_ids.txt; once 200 are PUBLISHED, bench held into held.json, then failed_at and ${fault%; }"
    echo "Step 4: the nodes stay stopped together for TARANTINO_FAULT_SECONDS"
    echo "Step 5: restored_at and ${restore%; }"
    echo "Step 6: wait for the declared recovery condition: both tranches PUBLISHED, every alive worker ready on the index version of GET /index/status, under_replicated 0, and 30 s of load without a failure or a timeout"
    echo "Step 7: bench integrity, checks equivalence workload/expected/corpus-queries.json on every instance, and placement/<worker>-recovered.json"
    echo "Step 8: the load stops, cluster/collect.sh <run dir>, and bench availability <run dir> into timeline.csv and summary.csv"
}

run_scenario() {
    if (( $# != 2 )) || [[ $2 != --dry-run ]]; then
        fail_usage
    fi
    case $1 in
        local | grid) ;;
        *) fail_usage ;;
    esac
    print_scenario_row
    echo "Expected behaviour in design $1 (SPEC 8.3): $(expected_behaviour "$1")"
    echo "Bounds with cluster/timing.env: $(expected_bounds "$1")"
    print_steps "$1"
}
