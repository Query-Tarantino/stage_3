#!/bin/sh
set -eu

CONF_DIR="${GATEWAY_CONF_DIR:-/etc/nginx/conf.d}"
NGINX_BIN="${GATEWAY_NGINX_BIN:-nginx}"
CONSUL_TEMPLATE_BIN="${GATEWAY_CONSUL_TEMPLATE_BIN:-consul-template}"
CONSUL_TEMPLATE_CONFIG="${GATEWAY_CONSUL_TEMPLATE_CONFIG:-/etc/consul-template/config.hcl}"

ROUTING="${TARANTINO_ROUTING:-readiness}"
GATEWAY_RETRY="${TARANTINO_GATEWAY_RETRY:-on}"
PUBLIC_PORT="${TARANTINO_PUBLIC_PORT:-80}"
CONSUL_URL="${TARANTINO_CONSUL:-http://127.0.0.1:8500}"

case "${ROUTING}" in
    readiness|liveness)
        ;;
    *)
        printf 'Invalid TARANTINO_ROUTING=%s (expected readiness or liveness)\n' "${ROUTING}" >&2
        exit 1
        ;;
esac

case "${GATEWAY_RETRY}" in
    on|off)
        ;;
    *)
        printf 'Invalid TARANTINO_GATEWAY_RETRY=%s (expected on or off)\n' "${GATEWAY_RETRY}" >&2
        exit 1
        ;;
esac

case "${PUBLIC_PORT}" in
    ''|*[!0-9]*)
        printf 'Invalid TARANTINO_PUBLIC_PORT=%s (expected integer 1..65535)\n' "${PUBLIC_PORT}" >&2
        exit 1
        ;;
esac

if [ "${PUBLIC_PORT}" -lt 1 ] || [ "${PUBLIC_PORT}" -gt 65535 ]; then
    printf 'Invalid TARANTINO_PUBLIC_PORT=%s (expected integer 1..65535)\n' "${PUBLIC_PORT}" >&2
    exit 1
fi

mkdir -p "${CONF_DIR}"

printf 'listen %s;\n' "${PUBLIC_PORT}" > "${CONF_DIR}/public-listen.conf"

if [ "${GATEWAY_RETRY}" = "on" ]; then
    cat > "${CONF_DIR}/public-retry.conf" <<'EOF'
proxy_next_upstream error timeout http_503;
proxy_next_upstream_tries 2;
proxy_next_upstream_timeout 15s;
EOF
else
    cat > "${CONF_DIR}/public-retry.conf" <<'EOF'
proxy_next_upstream off;
EOF
fi

cat > "${CONF_DIR}/upstreams.conf" <<'EOF'
upstream query_ready {
    zone query_ready 64k;
    keepalive 32;
    keepalive_timeout 20s;
    server 127.0.0.1:1 down;
}

upstream workers {
    zone workers 64k;
    keepalive 32;
    keepalive_timeout 20s;
    server 127.0.0.1:1 down;
}

upstream control {
    zone control 64k;
    keepalive 32;
    keepalive_timeout 20s;
    server 127.0.0.1:1 down;
}
EOF

export TARANTINO_ROUTING="${ROUTING}"
export CONSUL_HTTP_ADDR="${CONSUL_URL}"

"${NGINX_BIN}" -t
"${NGINX_BIN}"
exec "${CONSUL_TEMPLATE_BIN}" -config="${CONSUL_TEMPLATE_CONFIG}"
