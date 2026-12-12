FROM hashicorp/consul-template:0.41.4 AS consul-template
FROM nginx:1.27.5-alpine

COPY --from=consul-template /bin/consul-template /usr/local/bin/consul-template
COPY cluster/gateway/nginx.conf /etc/nginx/nginx.conf
COPY cluster/gateway/upstreams.ctmpl /etc/consul-template/upstreams.ctmpl
COPY cluster/gateway/consul-template.hcl /etc/consul-template/config.hcl
COPY cluster/gateway/reload.sh /usr/local/bin/gateway-reload.sh
COPY cluster/gateway/entrypoint.sh /usr/local/bin/gateway-entrypoint.sh

RUN apk add --no-cache coreutils \
    && chmod +x /usr/local/bin/gateway-reload.sh /usr/local/bin/gateway-entrypoint.sh \
    && mkdir -p /etc/nginx/conf.d /var/log/nginx

ENTRYPOINT ["/usr/local/bin/gateway-entrypoint.sh"]
