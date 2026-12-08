#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."
source cluster/lib.sh

readonly WRONG_USAGE=2
readonly CHECK_ONLY=--check
readonly MIRROR_VOLUME=mirror
readonly MIRROR_PATH=/data/mirror
readonly CORPUS_PATH=/corpus
readonly REPOSITORY_PATH=/repo
readonly CHECK_SCRIPT=cluster/corpus/check-mirror.sh

fail_usage() {
    echo "Usage: $0 [$CHECK_ONLY]: fills the $MIRROR_VOLUME volume of every node from $CORPUS_IMAGE and checks it against $CORPUS_CHECKSUMS; with $CHECK_ONLY it only checks" >&2
    exit "$WRONG_USAGE"
}

fill() {
    on_node "$1" "docker volume create $MIRROR_VOLUME >/dev/null && docker run --rm --pull never --volume $MIRROR_VOLUME:$MIRROR_PATH $CORPUS_REFERENCE sh -c 'rm -rf $MIRROR_PATH/* && cp -R $CORPUS_PATH/. $MIRROR_PATH/'"
}

check() {
    on_node "$1" "cd $NODE_DIRECTORY/$NODE_CLONE && docker run --rm --pull never --volume $MIRROR_VOLUME:$MIRROR_PATH:ro --volume \"\$PWD:$REPOSITORY_PATH:ro\" $CORPUS_REFERENCE sh $REPOSITORY_PATH/$CHECK_SCRIPT $MIRROR_PATH $REPOSITORY_PATH/$CORPUS_CHECKSUMS" |
        sed "s/^/$1: /"
}

fill_and_check() {
    fill "$1"
    check "$1"
}

main() {
    if [[ $# -gt 1 || ($# -eq 1 && $1 != "$CHECK_ONLY") ]]; then
        fail_usage
    fi
    read_inventory
    CORPUS_REFERENCE=$(corpus_image)
    local nodes
    read -r -a nodes <<< "$TARANTINO_NODES"
    if [[ $# -eq 1 ]]; then
        on_each_node check "${nodes[@]}"
    else
        on_each_node fill_and_check "${nodes[@]}"
    fi
}

main "$@"
