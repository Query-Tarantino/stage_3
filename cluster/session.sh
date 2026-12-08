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
readonly KIB_PER_MIB=1024
readonly KIB_PER_GIB=1048576
readonly MINIMUM_FREE_GIB=20
readonly HEAPS_PER_NODE=4
readonly MINIMUM_HEAP_GIB=2
readonly PUBLIC_PORT=80
readonly FALLBACK_PUBLIC_PORT=8080
readonly COMPOSE_VERSION=v2.33.0
readonly COMPOSE_SHA256=6395dbb256db6ea28d5c6695bc9bc33866c07ad1c93792f8d85857f1c21c34ee
readonly COMPOSE_URL=https://github.com/docker/compose/releases/download/$COMPOSE_VERSION/docker-compose-linux-x86_64
readonly COMPOSE_PLUGIN=.docker/cli-plugins/docker-compose
readonly NODE_FACTS=cluster/node-facts.sh
readonly NODE_FILES=(cluster workload)
readonly RUNS=benchmarks/runs

NODES=()
ADDRESSES=()
PROBLEMS=()

fail_usage() {
    echo "Usage: $0 start <full commit SHA> <host of n1> <host of n2> <host of n3> [<host of n4> ...]" >&2
    echo "       $0 end" >&2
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
        [[ $(repository_commit "$CLONE" 2>/dev/null) == "$commit" ]] || fail "$CLONE holds another commit; remove it to start a session at $commit"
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

fact() {
    sed -n "s/^$2=//p" "$FACTS/$1" | head -n 1
}

gather_facts() {
    local operator=$1 marker=$2 index
    touch "$SESSION_DIRECTORY/.home-$marker-operator"
    for index in "${!NODES[@]}"; do
        ssh -o BatchMode=yes "$(ssh_destination "${ADDRESSES[index]}")" sh -s -- "$operator" "$marker-${NODES[index]}" \
            < "$NODE_FACTS" > "$FACTS/${NODES[index]}" &
    done
    wait
}

own_home_markers() {
    local marker=$1 index count
    for index in "${!NODES[@]}"; do
        count=$(ssh -o BatchMode=yes "$(ssh_destination "${ADDRESSES[index]}")" \
            "ls -a tarantino | grep -c '^\.home-$marker-'; rm -f tarantino/.home-$marker-${NODES[index]}")
        ((count == 1)) || PROBLEMS+=("${NODES[index]} shares its home with another computer of the session (NFS?): each node needs its own ~/tarantino")
    done
    rm -f "$SESSION_DIRECTORY/.home-$marker-operator"
}

to_gib() {
    echo $(( (${1:-0} + KIB_PER_GIB / 2) / KIB_PER_GIB ))
}

heap_kib() {
    local heap=$1 number=${1%[gGmM]}
    case ${heap: -1} in
        g | G) echo $((number * KIB_PER_GIB)) ;;
        m | M) echo $((number * KIB_PER_MIB)) ;;
        *) fail "$RESOURCES has TARANTINO_WORKER_HEAP=$heap, which is not <n>g or <n>m" ;;
    esac
}

write_resources() {
    local node smallest=0 ram heap port=$PUBLIC_PORT
    for node in "${NODES[@]}"; do
        ram=$(to_gib "$(fact "$node" ram_kib)")
        if ((smallest == 0 || ram < smallest)); then
            smallest=$ram
        fi
        if [[ $(fact "$node" rootless) == yes ]] && (($(fact "$node" unprivileged_port_start) > PUBLIC_PORT)); then
            port=$FALLBACK_PUBLIC_PORT
        fi
    done
    heap=$((smallest / HEAPS_PER_NODE))
    ((heap >= MINIMUM_HEAP_GIB)) || heap=$MINIMUM_HEAP_GIB
    printf 'TARANTINO_WORKER_HEAP=%sg\nTARANTINO_PUBLIC_PORT=%s\n' "$heap" "$port" > "$RESOURCES"
    echo "F0: wrote $RESOURCES with TARANTINO_WORKER_HEAP=${heap}g and TARANTINO_PUBLIC_PORT=$port; commit it to dev"
}

check_node() {
    local node=$1 first=${NODES[0]} heap=$2 missing free ram
    missing=$(sed -n 's/^missing=//p' "$FACTS/$node" | paste -s -d ' ' -)
    [[ -z $missing ]] || PROBLEMS+=("$node lacks $missing")
    if [[ $(fact "$node" docker) != yes ]]; then
        PROBLEMS+=("Docker does not answer your user on $node: it needs the docker group or rootless Docker")
        return
    fi
    [[ $(fact "$node" rootless) == $(fact "$first" rootless) ]] || PROBLEMS+=("$node and $first do not both run rootless Docker")
    [[ $(fact "$node" cpu) == $(fact "$first" cpu) ]] || PROBLEMS+=("$node has another CPU than $first: $(fact "$node" cpu)")
    [[ $(fact "$node" cores) == $(fact "$first" cores) ]] || PROBLEMS+=("$node has $(fact "$node" cores) cores and $first $(fact "$first" cores)")
    ram=$(fact "$node" ram_kib)
    [[ $(to_gib "$ram") == $(to_gib "$(fact "$first" ram_kib)") ]] || PROBLEMS+=("$node has $(to_gib "$ram") GiB of RAM and $first $(to_gib "$(fact "$first" ram_kib)")")
    (($(to_gib "$ram") * KIB_PER_GIB >= HEAPS_PER_NODE * heap)) || PROBLEMS+=("$node has $(to_gib "$ram") GiB of RAM, below $HEAPS_PER_NODE times TARANTINO_WORKER_HEAP")
    free=$(fact "$node" free_kib)
    ((free >= MINIMUM_FREE_GIB * KIB_PER_GIB)) || PROBLEMS+=("$node has $(to_gib "$free") GiB free for Docker, below $MINIMUM_FREE_GIB")
    if [[ $(fact "$node" rootless) == yes ]] && (($(fact "$node" unprivileged_port_start) > $(file_value "$RESOURCES" TARANTINO_PUBLIC_PORT))); then
        PROBLEMS+=("rootless Docker on $node cannot publish port $(file_value "$RESOURCES" TARANTINO_PUBLIC_PORT)")
    fi
    [[ -n $(fact "$node" interface) ]] || PROBLEMS+=("$node has no route to this operator machine")
}

install_compose() {
    local node index binary=
    for index in "${!NODES[@]}"; do
        node=${NODES[index]}
        if [[ -n $(fact "$node" compose) ]]; then
            continue
        fi
        if [[ -z $binary ]]; then
            binary=$FACTS/docker-compose
            curl -fsSL -o "$binary" "$COMPOSE_URL" || fail "Cannot download Docker Compose $COMPOSE_VERSION"
            echo "$COMPOSE_SHA256  $binary" | sha256sum -c --status || fail "Docker Compose $COMPOSE_VERSION does not match its SHA-256"
        fi
        echo "Installing Docker Compose $COMPOSE_VERSION on $node in ~/$COMPOSE_PLUGIN"
        ssh -o BatchMode=yes "$(ssh_destination "${ADDRESSES[index]}")" \
            "mkdir -p $(dirname "$COMPOSE_PLUGIN") && cat > $COMPOSE_PLUGIN && chmod +x $COMPOSE_PLUGIN" < "$binary"
    done
}

check_nodes() {
    local operator marker node heap
    operator=$(ip -4 route get "${ADDRESSES[0]}" | sed -n 's/.* src \([^ ]*\).*/\1/p')
    marker=$(date +%s)-$$
    gather_facts "$operator" "$marker"
    own_home_markers "$marker"
    if [[ ! -f $RESOURCES ]]; then
        write_resources
    fi
    heap=$(heap_kib "$(file_value "$RESOURCES" TARANTINO_WORKER_HEAP)")
    for node in "${NODES[@]}"; do
        check_node "$node" "$heap"
        echo "$node: $(fact "$node" os), $(fact "$node" cpu), $(fact "$node" cores) cores, $(to_gib "$(fact "$node" ram_kib)") GiB," \
            "$(to_gib "$(fact "$node" free_kib)") GiB free, rootless Docker: $(fact "$node" rootless), interface $(fact "$node" interface)"
    done
    if ((${#PROBLEMS[@]} > 0)); then
        printf '%s\n' "${PROBLEMS[@]}" >&2
        fail "The session cannot use these computers: replace the ones above with free ones and run session.sh start again"
    fi
    install_compose
}

write_inventory() {
    local index
    {
        echo "TARANTINO_NODES=\"${NODES[*]}\""
        for index in "${!NODES[@]}"; do
            echo "TARANTINO_ADDRESS_${NODES[index]}=${ADDRESSES[index]}"
            echo "TARANTINO_INTERFACE_${NODES[index]}=$(fact "${NODES[index]}" interface)"
        done
    } > "$INVENTORY"
}

copy_to_node() {
    tar -C "$CLONE" -czf - "${NODE_FILES[@]}" |
        on_node "$1" "rm -rf $NODE_DIRECTORY/$NODE_CLONE && mkdir -p $NODE_DIRECTORY/$NODE_CLONE && tar -C $NODE_DIRECTORY/$NODE_CLONE -xzf -"
}

measure_network() {
    local session_id=$1 run_id
    shift
    printf 'SESSION_ID=%s\nDOCKER_ROOTLESS=%s\n' "$session_id" "$(fact "${NODES[0]}" rootless)" > "$SESSION_ENV_FILE"
    run_id=$(cluster/bench.sh manifest start "$RUNS" lab-network 0 -- cluster/session.sh start "$@" | tr -d '\r' | tail -n 1)
    [[ -n $run_id ]] || fail "bench manifest start opened no lab-network run"
    printf 'LAB_NETWORK_RUN_ID=%s\n' "$run_id" >> "$SESSION_ENV_FILE"
    cluster/bench.sh network "$RUNS/$run_id"
    cluster/bench.sh manifest finish "$RUNS/$run_id"
}

start() {
    local commit=$1 session_id index
    shift
    session_id=$(date +%Y%m%d-%H%M%S)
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
    FACTS=$(mktemp -d)
    trap 'rm -rf "$FACTS"' EXIT
    check_nodes
    write_inventory
    read_inventory
    on_each_node copy_to_node "${NODES[@]}"
    cluster/images.sh "$commit"
    cluster/sync-mirror.sh
    measure_network "$session_id" "$commit" "$@"
    echo "Session $session_id is ready at $commit on ${NODES[*]}"
}

end_session() {
    local session_id branch name email token path paths=()
    cd "$CLONE"
    source cluster/lib.sh
    session_id=$(file_value "$SESSION_ENV_FILE" SESSION_ID)
    [[ -n $session_id ]] || fail "$SESSION_ENV_FILE has no SESSION_ID: no session was started here"
    branch=runs/$session_id
    cluster/teardown.sh
    read -r -p "Name for the commit of the runs: " name
    read -r -p "Email for the commit of the runs: " email
    run_git "$CLONE" checkout --quiet -B "$branch"
    for path in "$RUNS" "$RESOURCES"; do
        if [[ -e $path ]]; then
            paths+=("$path")
        fi
    done
    run_git "$CLONE" add "${paths[@]}"
    if run_git "$CLONE" diff --cached --quiet; then
        echo "No runs to push"
    else
        run_git "$CLONE" -c user.name="$name" -c user.email="$email" commit --quiet -m "Add the runs of session $session_id"
        read -r -s -p "GitHub token to push $branch (nothing stores it): " token
        echo
        run_git "$CLONE" -c "http.extraHeader=Authorization: Basic $(printf 'x-access-token:%s' "$token" | base64 | tr -d '\n')" \
            push --quiet "$REPOSITORY_URL" "$branch"
        echo "Pushed $branch: open a pull request from it to dev"
    fi
    docker logout >/dev/null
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
        end)
            [[ $# -eq 1 ]] || fail_usage
            if ! running_from_clone; then
                exec bash "$CLONE/cluster/session.sh" end
            fi
            end_session
            ;;
        *) fail_usage ;;
    esac
}

main "$@"
