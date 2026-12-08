#!/usr/bin/env bash
set -euo pipefail

readonly WRONG_USAGE=2
readonly FULL_COMMIT='^[0-9a-f]{40}$'
readonly REPOSITORY=Query-Tarantino/stage_3
readonly REPOSITORY_URL=https://github.com/$REPOSITORY.git
readonly RAW_URL=https://raw.githubusercontent.com/$REPOSITORY
readonly GITHUB_URL=https://github.com
readonly DOCKER_HUB_URL=https://registry-1.docker.io/v2/
readonly DOCKER_HUB_ANSWER=401
readonly SESSION_DIRECTORY=$HOME/tarantino
readonly CLONE=$SESSION_DIRECTORY/stage_3
readonly SSH_KEYS=("$HOME/.ssh/id_ed25519" "$HOME/.ssh/id_ecdsa" "$HOME/.ssh/id_rsa")
readonly SSH_TIMEOUT_SECONDS=10
readonly OPERATOR_COMMANDS=(curl ssh ssh-copy-id ssh-keygen docker gzip tar sha256sum getent ip awk)
readonly MINIMUM_NODES=3

NODES=()
ADDRESSES=()

fail_usage() {
    echo "Usage: $0 start <full commit SHA> <host of n1> <host of n2> <host of n3> [<host of n4> ...]" >&2
    exit "$WRONG_USAGE"
}

fail() {
    echo "$*" >&2
    exit 1
}

running_from_clone() {
    [[ -d $CLONE/cluster && "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)" == "$(cd "$CLONE/cluster" && pwd -P)" ]]
}

check_operator() {
    local command missing=()
    for command in "${OPERATOR_COMMANDS[@]}"; do
        command -v "$command" >/dev/null || missing+=("$command")
    done
    ((${#missing[@]} == 0)) || fail "This operator machine lacks ${missing[*]}"
    curl -fsS -o /dev/null "$GITHUB_URL" || fail "This operator machine cannot reach GitHub at $GITHUB_URL"
    [[ $(curl -sS -o /dev/null -w '%{http_code}' "$DOCKER_HUB_URL") == "$DOCKER_HUB_ANSWER" ]] ||
        fail "This operator machine cannot reach Docker Hub at $DOCKER_HUB_URL"
    docker info >/dev/null 2>&1 || fail "Docker does not answer $(id -un) on this operator machine: it needs the docker group or rootless Docker"
}

clone() {
    local commit=$1 lib
    lib=$(curl -fsSL "$RAW_URL/$commit/cluster/lib.sh") || fail "GitHub has no cluster/lib.sh at $commit"
    source /dev/stdin <<< "$lib"
    if [[ -d $CLONE ]]; then
        [[ $(repository_commit "$CLONE") == "$commit" ]] || fail "$CLONE holds another commit; remove it to start a session at $commit"
        return
    fi
    echo "Cloning $commit into $CLONE"
    mkdir -p "$CLONE"
    run_git "$CLONE" init --quiet
    run_git "$CLONE" remote add origin "$REPOSITORY_URL"
    run_git "$CLONE" fetch --quiet --depth 1 origin "$commit"
    run_git "$CLONE" checkout --quiet --detach FETCH_HEAD
}

ensure_ssh_key() {
    local key
    for key in "${SSH_KEYS[@]}"; do
        if [[ -f $key && -f $key.pub ]]; then
            return
        fi
    done
    key=${SSH_KEYS[0]}
    if [[ -f $key ]]; then
        ssh-keygen -y -f "$key" > "$key.pub"
    else
        ssh-keygen -q -t ed25519 -N '' -f "$key"
    fi
}

address_of() {
    local address
    address=$(getent ahostsv4 "$1" | awk 'NR == 1 { print $1 }')
    [[ -n $address ]] || fail "Cannot resolve $1"
    echo "$address"
}

reaches() {
    ssh -o BatchMode=yes -o StrictHostKeyChecking=accept-new -o ConnectTimeout="$SSH_TIMEOUT_SECONDS" "$(ssh_destination "$1")" true 2>/dev/null
}

grant_access() {
    local host=$1 address=$2
    if reaches "$address"; then
        return
    fi
    echo "Installing your SSH key on $host ($address); it asks for your password once"
    ssh-copy-id -o StrictHostKeyChecking=accept-new "$(ssh_destination "$address")" ||
        fail "Cannot reach $host ($address) over SSH: it needs an SSH server and your password"
    reaches "$address" || fail "Cannot reach $host ($address) over SSH with a key"
}

start() {
    local commit=$1 index
    shift
    check_operator
    if ! running_from_clone; then
        clone "$commit"
        exec bash "$CLONE/cluster/session.sh" start "$commit" "$@"
    fi
    cd "$CLONE"
    source cluster/lib.sh
    [[ $(repository_commit "$PWD") == "$commit" ]] || fail "$CLONE is not at $commit"
    ensure_ssh_key
    for index in $(seq 1 $#); do
        NODES+=("n$index")
        ADDRESSES+=("$(address_of "${!index}")")
        grant_access "${!index}" "${ADDRESSES[index - 1]}"
    done
    echo "Reached every computer of a session at $commit over SSH: ${NODES[*]}"
}

main() {
    case ${1:-} in
        start)
            if [[ $# -lt $((MINIMUM_NODES + 2)) || ! $2 =~ $FULL_COMMIT ]]; then
                fail_usage
            fi
            shift
            start "$@"
            ;;
        *) fail_usage ;;
    esac
}

main "$@"
