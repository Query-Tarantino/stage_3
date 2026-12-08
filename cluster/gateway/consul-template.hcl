consul {
  retry {
    enabled = true
    attempts = 0
    backoff = "250ms"
    max_backoff = "5s"
  }
}

wait {
  min = "0s"
  max = "0s"
}

template {
  source = "/etc/consul-template/upstreams.ctmpl"
  destination = "/etc/nginx/conf.d/upstreams.conf"
  error_on_missing_key = false
  exec {
    command = ["/usr/local/bin/gateway-reload.sh"]
  }
}
