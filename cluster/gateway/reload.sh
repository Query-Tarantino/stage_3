#!/bin/sh
set -eu

CONF_DIR="${GATEWAY_CONF_DIR:-/etc/nginx/conf.d}"
UPSTREAMS_FILE="${CONF_DIR}/upstreams.conf"
NGINX_BIN="${GATEWAY_NGINX_BIN:-nginx}"
GATEWAY_NODE="${TARANTINO_NODE:-unknown}"

"${NGINX_BIN}" -t >/dev/null
"${NGINX_BIN}" -s reload

members="$(
    awk '
        /^upstream[[:space:]]+query_ready[[:space:]]*\{/ { in_block = 1; next }
        in_block && /^\}/ { in_block = 0; next }
        in_block && /^[[:space:]]*server[[:space:]]+/ {
            if ($0 !~ /[[:space:]]down;/) {
                gsub(/[;\r]/, "", $2)
                print $2
            }
        }
    ' "${UPSTREAMS_FILE}" | LC_ALL=C sort | awk '{ gsub(/\r/, ""); if (NR > 1) printf ","; printf "%s", $0 }'
)"

if [ -z "${members}" ]; then
    members="-"
fi

timestamp="$(date -u +"%Y-%m-%dT%H:%M:%S.%3NZ")"
case "${timestamp}" in
    *N*) timestamp="$(date -u +"%Y-%m-%dT%H:%M:%S").000Z" ;;
esac
printf 'routing upstream=query_ready members=%s at=%s gateway=%s\n' "${members}" "${timestamp}" "${GATEWAY_NODE}"
