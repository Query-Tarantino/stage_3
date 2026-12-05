#!/usr/bin/env bash

readonly GIT_IMAGE=alpine/git:2.54.1
readonly BENCH_IMAGE=querytarantino/tarantino-bench

repository_commit() {
    local repository=$1
    if command -v git >/dev/null; then
        git -C "$repository" rev-parse HEAD
    else
        docker run --rm --user "$(id -u):$(id -g)" --volume "$repository:/git" "$GIT_IMAGE" \
            -c safe.directory=/git rev-parse HEAD
    fi
}

run_from_bench_image() {
    local jar=$1 variable
    shift
    local arguments=(run --rm --pull never --network host
        --user "$(id -u):$(id -g)"
        --volume /etc/passwd:/etc/passwd:ro
        --volume /etc/group:/etc/group:ro
        --volume "$HOME/.ssh:$HOME/.ssh:ro"
        --volume "$PWD:/repo")
    for variable in $(compgen -e); do
        if [[ $variable == TARANTINO_* ]]; then
            arguments+=(--env "$variable")
        fi
    done
    arguments+=(--entrypoint java "$BENCH_IMAGE:$(repository_commit "$PWD")" -jar "$jar")
    exec docker "${arguments[@]}" "$@"
}
