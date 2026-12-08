#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."
source cluster/lib.sh

readonly WRONG_USAGE=2
readonly FULL_COMMIT='^[0-9a-f]{40}$'
readonly NODE_COMPOSE=cluster/compose.node.yml

fail_usage() {
    echo "Usage: $0 <full commit SHA>" >&2
    exit "$WRONG_USAGE"
}

pull_once() {
    local reference=$1
    if docker image inspect "$reference" >/dev/null 2>&1; then
        return
    fi
    if ! docker pull --quiet "$reference"; then
        echo "Could not pull $reference: only the commits of dev and main have images, so start the session at one of them;" \
            "if Docker Hub refused the pull, log in with the team's read-only token and run session.sh start again" >&2
        exit 1
    fi
}

load_on_every_node() {
    local node failed=0 loads=()
    docker save "$@" | gzip > "$ARCHIVE"
    for node in $TARANTINO_NODES; do
        echo "Loading $* on $node"
        on_node "$node" 'gunzip | docker load --quiet' < "$ARCHIVE" &
        loads+=("$node:$!")
    done
    for node in "${loads[@]}"; do
        if ! wait "${node#*:}"; then
            echo "Could not load the images on ${node%%:*}" >&2
            failed=1
        fi
    done
    return "$failed"
}

images_of() {
    echo "$BENCH_IMAGE:$1"
    corpus_image
    sed -n 's/^ *image: *//p' "$NODE_COMPOSE" | sed "s/\${IMAGE_TAG[^}]*}/$1/" | sort -u
}

main() {
    if [[ $# -ne 1 || ! $1 =~ $FULL_COMMIT ]]; then
        fail_usage
    fi
    local reference references
    mapfile -t references < <(images_of "$1")
    for reference in "${references[@]}"; do
        pull_once "$reference"
    done
    read_inventory
    ARCHIVE=$(mktemp)
    trap 'rm -f "$ARCHIVE"' EXIT
    load_on_every_node "${references[@]}"
}

main "$@"
