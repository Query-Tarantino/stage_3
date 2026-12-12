#!/bin/sh
set -eu

CONSUL_BIN="${CONSUL_BIN:-consul}"
CONFIG_DIR="${CONSUL_CONFIG_DIR:-/consul/config}"
ROLE="${CONSUL_ROLE:-}"
NODE_NAME="${TARANTINO_NODE:-}"
ADVERTISE_HOST="${TARANTINO_ADVERTISE_HOST:-}"
BIND_HOST="${CONSUL_BIND_HOST:-${ADVERTISE_HOST}}"
JOIN_LIST="${CONSUL_JOIN:-}"
BOOTSTRAP_EXPECT="${CONSUL_BOOTSTRAP_EXPECT:-}"

case "${ROLE}" in
    server)
        CONFIG_FILE="${CONFIG_DIR}/server.json"
        ;;
    client)
        CONFIG_FILE="${CONFIG_DIR}/client.json"
        ;;
    *)
        printf 'Invalid or missing CONSUL_ROLE=%s (expected server or client)\n' "${ROLE}" >&2
        exit 1
        ;;
esac

if [ ! -f "${CONFIG_FILE}" ]; then
    printf 'Consul configuration file not found: %s\n' "${CONFIG_FILE}" >&2
    exit 1
fi

if [ -z "${NODE_NAME}" ]; then
    printf 'TARANTINO_NODE is required\n' >&2
    exit 1
fi

if [ -z "${ADVERTISE_HOST}" ]; then
    printf 'TARANTINO_ADVERTISE_HOST is required\n' >&2
    exit 1
fi

if [ -n "${BOOTSTRAP_EXPECT}" ]; then
    if [ "${ROLE}" != "server" ]; then
        printf 'CONSUL_BOOTSTRAP_EXPECT is only valid for role server\n' >&2
        exit 1
    fi
    case "${BOOTSTRAP_EXPECT}" in
        ''|*[!0-9]*|0)
            printf 'Invalid CONSUL_BOOTSTRAP_EXPECT=%s (expected positive integer)\n' "${BOOTSTRAP_EXPECT}" >&2
            exit 1
            ;;
    esac
fi

if [ "${ROLE}" = "client" ] && [ -z "${JOIN_LIST}" ]; then
    printf 'CONSUL_JOIN is required for role client\n' >&2
    exit 1
fi

set -- agent \
    "-config-file=${CONFIG_FILE}" \
    "-node=${NODE_NAME}" \
    "-bind=${BIND_HOST}" \
    "-advertise=${ADVERTISE_HOST}"

if [ -n "${CONSUL_CLIENT_HOST:-}" ]; then
    set -- "$@" "-client=${CONSUL_CLIENT_HOST}"
fi

if [ -n "${BOOTSTRAP_EXPECT}" ]; then
    set -- "$@" "-bootstrap-expect=${BOOTSTRAP_EXPECT}"
fi

if [ -n "${JOIN_LIST}" ]; then
    remaining="${JOIN_LIST},"
    while [ -n "${remaining}" ]; do
        peer="${remaining%%,*}"
        remaining="${remaining#*,}"
        if [ -n "${peer}" ]; then
            set -- "$@" "-retry-join=${peer}"
        fi
    done
fi

exec "${CONSUL_BIN}" "$@"
