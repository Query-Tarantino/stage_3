#!/usr/bin/env python3
"""Automated configuration and script checks for cluster/gateway, cluster/consul, and CI."""

import json
import os
import re
import shutil
import stat
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
GATEWAY_DIR = ROOT / "cluster" / "gateway"
CONSUL_DIR = ROOT / "cluster" / "consul"
CI_FILE = ROOT / ".github" / "workflows" / "ci.yml"


def find_sh() -> str:
    for candidate in (
        shutil.which("sh"),
        r"C:\Program Files\Git\bin\sh.exe",
        r"C:\Program Files\Git\usr\bin\sh.exe",
    ):
        if candidate and Path(candidate).exists():
            return candidate
    raise RuntimeError("POSIX sh not found")


def assert_eq(actual, expected, message: str) -> None:
    if actual != expected:
        raise AssertionError(f"{message}: expected {expected!r}, got {actual!r}")


def assert_true(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)


def check_consul_configs() -> None:
    server = json.loads((CONSUL_DIR / "server.json").read_text(encoding="utf-8"))
    client = json.loads((CONSUL_DIR / "client.json").read_text(encoding="utf-8"))

    assert_eq(server["datacenter"], "tarantino", "server datacenter")
    assert_eq(server["server"], True, "server flag")
    assert_eq(server["bootstrap_expect"], 3, "server bootstrap_expect")
    assert_eq(server["client_addr"], "0.0.0.0", "server client_addr")
    assert_eq(server["ports"]["http"], 8500, "server http port")
    assert_eq(server["ports"]["server"], 8300, "server rpc port")
    assert_eq(server["ports"]["serf_lan"], 8301, "server serf_lan port")
    assert_eq(server["ports"]["serf_wan"], 8302, "server serf_wan port")
    assert_eq(server["disable_update_check"], True, "server disable_update_check")
    assert_eq(server["disable_remote_exec"], True, "server disable_remote_exec")
    assert_eq(server["enable_local_script_checks"], False, "server enable_local_script_checks")

    assert_eq(client["datacenter"], "tarantino", "client datacenter")
    assert_eq(client["server"], False, "client flag")
    assert_eq(client["client_addr"], "127.0.0.1", "client client_addr must be localhost only")
    assert_eq(client["ports"]["http"], 8500, "client http port")
    assert_eq(client["ports"]["serf_lan"], 8301, "client serf_lan port")
    assert_eq(client["ports"]["serf_wan"], -1, "client serf_wan disabled")
    assert_eq(client["disable_update_check"], True, "client disable_update_check")
    assert_eq(client["disable_remote_exec"], True, "client disable_remote_exec")
    assert_eq(client["enable_local_script_checks"], False, "client enable_local_script_checks")

    for name, cfg in (("server.json", server), ("client.json", client)):
        assert_true("bind_addr" not in cfg, f"{name} must not hardcode bind_addr")
        assert_true("advertise_addr" not in cfg, f"{name} must not hardcode advertise_addr")
        assert_true("retry_join" not in cfg, f"{name} must not hardcode retry_join")
        raw = (CONSUL_DIR / name).read_text(encoding="utf-8")
        assert_true(not re.search(r"\b10\.\d+\.\d+\.\d+\b|\b192\.168\.", raw), f"{name} must not contain lab IPs")

    sample_vars = {
        "TARANTINO_WORKER_ID": "n1-w1",
        "TARANTINO_NODE": "n1",
        "TARANTINO_ADVERTISE_HOST": "10.0.0.11",
        "TARANTINO_PORT": "7000",
        "TARANTINO_INDEX_DESIGN": "local",
        "TARANTINO_CHECK_SECONDS": "2",
    }
    expected_services = {
        "worker.json.tmpl": ("tarantino-worker", "n1-w1", "http://10.0.0.11:7000/health", 7000),
        "query.json.tmpl": ("tarantino-query", "n1-w1-query", "http://10.0.0.11:7000/ready/query", 7000),
        "control.json.tmpl": ("tarantino-control", "control-n1", "http://10.0.0.11:7004/health", 7004),
    }
    for filename, (svc_name, svc_id, check_url, port) in expected_services.items():
        text = (CONSUL_DIR / "services" / filename).read_text(encoding="utf-8")
        for key, value in sample_vars.items():
            text = text.replace("${" + key + "}", value)
        assert_true("${" not in text, f"unsubstituted placeholder in {filename}")
        payload = json.loads(text)
        assert_eq(payload["Name"], svc_name, f"{filename} Name")
        assert_eq(payload["ID"], svc_id, f"{filename} ID")
        assert_eq(payload["Port"], port, f"{filename} Port")
        assert_eq(payload["Check"]["HTTP"], check_url, f"{filename} Check.HTTP")
        assert_eq(payload["Check"]["Method"], "GET", f"{filename} Check.Method")
        assert_eq(payload["Check"]["Interval"], "2s", f"{filename} Check.Interval")
        assert_eq(payload["Check"]["Timeout"], "1s", f"{filename} Check.Timeout")
        assert_eq(payload["Check"]["DeregisterCriticalServiceAfter"], "10m", f"{filename} deregister")
        assert_eq(set(payload["Meta"].keys()), {"worker_id", "node", "design"}, f"{filename} Meta keys")


def check_dockerfile_and_hcl() -> None:
    dockerfile = (GATEWAY_DIR / "Dockerfile").read_text(encoding="utf-8")
    assert_true(":latest" not in dockerfile, "Dockerfile must not use latest tag")
    assert_true("FROM hashicorp/consul-template:0.41.4" in dockerfile, "pinned consul-template image")
    assert_true("FROM nginx:1.27.5-alpine" in dockerfile, "pinned nginx image")
    for match in re.finditer(r"^COPY\s+(?!.*--from=)(\S+)\s+(\S+)", dockerfile, re.MULTILINE):
        src = ROOT / match.group(1)
        assert_true(src.exists(), f"Dockerfile COPY source missing: {match.group(1)}")

    hcl = (GATEWAY_DIR / "consul-template.hcl").read_text(encoding="utf-8")
    assert_true('min = "0s"' in hcl and 'max = "0s"' in hcl, "consul-template wait must be disabled (0s)")
    assert_true('source = "/etc/consul-template/upstreams.ctmpl"' in hcl, "template source")
    assert_true('destination = "/etc/nginx/conf.d/upstreams.conf"' in hcl, "template destination")
    assert_true('/usr/local/bin/gateway-reload.sh' in hcl, "reload command")


def check_brace_balance(text: str, name: str) -> None:
    depth = 0
    in_single = False
    for ch in text:
        if ch == "'":
            in_single = not in_single
        elif not in_single:
            if ch == "{":
                depth += 1
            elif ch == "}":
                depth -= 1
                assert_true(depth >= 0, f"unmatched '}}' in {name}")
    assert_eq(depth, 0, f"unclosed '{{' in {name}")


def render_upstreams(routing: str, services: dict[str, list[tuple[str, int]]]) -> str:
    query_service = "tarantino-worker" if routing == "liveness" else "tarantino-query"
    blocks = [
        ("query_ready", f"{query_service}|passing"),
        ("workers", "tarantino-worker|passing"),
        ("control", "tarantino-control|passing"),
    ]
    out = []
    for upstream_name, query in blocks:
        out.append(f"upstream {upstream_name} {{")
        out.append(f"    zone {upstream_name} 64k;")
        entries = services.get(query, [])
        if entries:
            for addr, port in entries:
                out.append(f"    server {addr}:{port} max_fails=1 fail_timeout=10s;")
        else:
            out.append("    server 127.0.0.1:1 down;")
        out.append("}")
        out.append("")
    return "\n".join(out)


def check_upstreams_template() -> None:
    tmpl = (GATEWAY_DIR / "upstreams.ctmpl").read_text(encoding="utf-8")
    opens = len(re.findall(r"\{\{-?\s*(if|with|range)\b", tmpl))
    ends = len(re.findall(r"\{\{-?\s*end\s*-?\}\}", tmpl))
    assert_eq(opens, ends, "balanced Go template blocks in upstreams.ctmpl")
    assert_true('env "TARANTINO_ROUTING"' in tmpl, "TARANTINO_ROUTING toggle in upstreams.ctmpl")
    assert_true("%s|passing" in tmpl, "explicit |passing health filter for query_ready")
    assert_true('"tarantino-worker|passing"' in tmpl, "explicit |passing health filter for workers")
    assert_true('"tarantino-control|passing"' in tmpl, "explicit |passing health filter for control")
    for upstream in ("query_ready", "workers", "control"):
        assert_true(f"zone {upstream} 64k;" in tmpl, f"shared zone for {upstream}")
    assert_eq(tmpl.count("server 127.0.0.1:1 down;"), 3, "down placeholder for all 3 upstreams")
    assert_eq(tmpl.count("max_fails=1 fail_timeout=10s;"), 3, "max_fails/fail_timeout on all 3 upstreams")

    empty_rendered = render_upstreams("readiness", {})
    check_brace_balance(empty_rendered, "rendered empty upstreams")
    assert_eq(empty_rendered.count("server 127.0.0.1:1 down;"), 3, "empty render down placeholders")

    readiness_rendered = render_upstreams(
        "readiness",
        {
            "tarantino-query|passing": [("10.0.0.11", 7000)],
            "tarantino-worker|passing": [("10.0.0.11", 7000), ("10.0.0.12", 7000)],
            "tarantino-control|passing": [("10.0.0.11", 7004)],
        },
    )
    check_brace_balance(readiness_rendered, "rendered readiness upstreams")
    assert_true("10.0.0.12:7000" not in readiness_rendered.split("upstream workers")[0], "readiness excludes non-ready worker")

    liveness_rendered = render_upstreams(
        "liveness",
        {
            "tarantino-query|passing": [("10.0.0.11", 7000)],
            "tarantino-worker|passing": [("10.0.0.11", 7000), ("10.0.0.12", 7000)],
            "tarantino-control|passing": [("10.0.0.11", 7004)],
        },
    )
    check_brace_balance(liveness_rendered, "rendered liveness upstreams")
    assert_true("10.0.0.12:7000" in liveness_rendered.split("upstream workers")[0], "liveness routes to tarantino-worker")


def check_nginx_conf() -> None:
    conf = (GATEWAY_DIR / "nginx.conf").read_text(encoding="utf-8")
    check_brace_balance(conf, "nginx.conf")

    required_directives = [
        "worker_processes auto;",
        "proxy_connect_timeout 1s;",
        "proxy_read_timeout 7s;",
        "proxy_cache off;",
        "proxy_ignore_client_abort off;",
        "proxy_intercept_errors off;",
        "proxy_set_header X-Request-Id $request_id;",
        "proxy_hide_header X-Request-Id;",
        "include /etc/nginx/conf.d/upstreams.conf;",
        "include /etc/nginx/conf.d/public-listen.conf;",
        "include /etc/nginx/conf.d/public-retry.conf;",
        "rewrite ^/documents/(.*)$ /search?q=$1? break;",
        "location = /search {",
        "location = /search/filters {",
        "location /books/ {",
        "listen 8081;",
        "proxy_next_upstream off;",
        "location /ingest/ {",
        "location /index/ {",
        "location /control/ {",
        "error_page 502 504 =503 @dependency_unavailable;",
        "add_header Retry-After 5 always;",
        "add_header X-Request-Id $request_id always;",
    ]
    for directive in required_directives:
        assert_true(directive in conf, f"missing nginx directive: {directive}")

    for forbidden_route in ("/health", "/ready/query", "/internal/"):
        assert_true(forbidden_route not in conf, f"internal route must not be proxied: {forbidden_route}")

    log_match = re.search(r"log_format\s+tarantino_json\s+escape=json\s+'([^']+)';", conf)
    assert_true(log_match is not None, "tarantino_json log_format missing")
    sample_log = log_match.group(1)
    replacements = {
        "$msec": "1763719500.250",
        "$request_id": "req-abc",
        "$request_method": "GET",
        "$request_uri": "/documents/pride+prejudice",
        "$status": "200",
        "$upstream_addr": "10.0.0.11:7000",
        "$upstream_status": "200",
        "$request_time": "0.012",
        "$upstream_response_time": "0.011",
    }
    for var, val in replacements.items():
        sample_log = sample_log.replace(var, val)
    parsed_log = json.loads(sample_log)
    assert_eq(
        set(parsed_log.keys()),
        {
            "time",
            "request_id",
            "method",
            "uri",
            "status",
            "upstream_addr",
            "upstream_status",
            "request_time",
            "upstream_response_time",
        },
        "JSON log keys must match SPEC §4.8",
    )

    for status_code, body_json in re.findall(r"return\s+(404|503)\s+'([^']+)';", conf):
        problem = json.loads(body_json)
        assert_eq(problem["type"], "about:blank", f"{status_code} problem type")
        assert_eq(problem["status"], int(status_code), f"{status_code} problem status")
        if status_code == "503":
            assert_eq(problem["code"], "DEPENDENCY_UNAVAILABLE", "503 problem code")
        else:
            assert_true("code" not in problem, "404 unknown route must omit code per SPEC §6.6")


def write_executable(path: Path, content: str) -> None:
    path.write_text(content, encoding="utf-8", newline="\n")
    path.chmod(path.stat().st_mode | stat.S_IXUSR)


def check_shell_scripts() -> None:
    sh = find_sh()
    scripts = [
        GATEWAY_DIR / "entrypoint.sh",
        GATEWAY_DIR / "reload.sh",
        CONSUL_DIR / "start-consul.sh",
    ]
    for script in scripts:
        raw = script.read_bytes()
        assert_true(b"\r" not in raw, f"{script.name} must use LF line endings for Linux containers")
        res = subprocess.run([sh, "-n", str(script)], capture_output=True, text=True)
        assert_eq(res.returncode, 0, f"sh -n failed for {script.name}: {res.stderr}")

    with tempfile.TemporaryDirectory() as tmp:
        tmp_path = Path(tmp)
        conf_dir = tmp_path / "conf.d"
        conf_dir.mkdir()
        log_file = tmp_path / "calls.log"

        fake_nginx = tmp_path / "fake-nginx.sh"
        write_executable(
            fake_nginx,
            f"#!/bin/sh\nprintf 'nginx %s\\n' \"$*\" >> '{log_file.as_posix()}'\n",
        )
        fake_ct = tmp_path / "fake-ct.sh"
        write_executable(
            fake_ct,
            f"#!/bin/sh\nprintf 'ct routing=%s consul=%s args=%s\\n' \"$TARANTINO_ROUTING\" \"$CONSUL_HTTP_ADDR\" \"$*\" >> '{log_file.as_posix()}'\n",
        )
        fake_consul = tmp_path / "fake-consul.sh"
        write_executable(
            fake_consul,
            f"#!/bin/sh\nprintf 'consul %s\\n' \"$*\" >> '{log_file.as_posix()}'\n",
        )

        (conf_dir / "upstreams.conf").write_text(
            "upstream query_ready {\n"
            "    zone query_ready 64k;\n"
            "    server 10.0.0.12:7000 max_fails=1 fail_timeout=10s;\n"
            "    server 10.0.0.11:7000 max_fails=1 fail_timeout=10s;\n"
            "}\n",
            encoding="utf-8",
            newline="\n",
        )
        env = os.environ.copy()
        env.update(
            {
                "GATEWAY_CONF_DIR": conf_dir.as_posix(),
                "GATEWAY_NGINX_BIN": fake_nginx.as_posix(),
                "GATEWAY_CONSUL_TEMPLATE_BIN": fake_ct.as_posix(),
                "GATEWAY_CONSUL_TEMPLATE_CONFIG": (GATEWAY_DIR / "consul-template.hcl").as_posix(),
                "TARANTINO_NODE": "n1",
            }
        )
        reload_res = subprocess.run([sh, str(GATEWAY_DIR / "reload.sh")], env=env, capture_output=True, text=True)
        assert_eq(reload_res.returncode, 0, f"reload.sh failed: {reload_res.stderr}")
        assert_true(
            re.match(
                r"^routing upstream=query_ready members=10\.0\.0\.11:7000,10\.0\.0\.12:7000 at=\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z gateway=n1$",
                reload_res.stdout.strip(),
            )
            is not None,
            f"unexpected routing log line: {reload_res.stdout!r}",
        )

        (conf_dir / "upstreams.conf").write_text(
            "upstream query_ready {\n    zone query_ready 64k;\n    server 127.0.0.1:1 down;\n}\n",
            encoding="utf-8",
            newline="\n",
        )
        empty_reload = subprocess.run([sh, str(GATEWAY_DIR / "reload.sh")], env=env, capture_output=True, text=True)
        assert_eq(empty_reload.returncode, 0, f"empty reload.sh failed: {empty_reload.stderr}")
        assert_true("members=- " in empty_reload.stdout, f"empty members should be '-': {empty_reload.stdout!r}")

        ep_default = subprocess.run([sh, str(GATEWAY_DIR / "entrypoint.sh")], env=env, capture_output=True, text=True)
        assert_eq(ep_default.returncode, 0, f"entrypoint.sh defaults failed: {ep_default.stderr}")
        assert_eq((conf_dir / "public-listen.conf").read_text(encoding="utf-8").strip(), "listen 80;", "default public port")
        retry_on = (conf_dir / "public-retry.conf").read_text(encoding="utf-8")
        assert_true("proxy_next_upstream error timeout http_503;" in retry_on, "retry on directive")
        assert_true("proxy_next_upstream_tries 2;" in retry_on, "retry tries")
        assert_true("proxy_next_upstream_timeout 15s;" in retry_on, "retry timeout")

        env_toggles = env.copy()
        env_toggles.update(
            {
                "TARANTINO_ROUTING": "liveness",
                "TARANTINO_GATEWAY_RETRY": "off",
                "TARANTINO_PUBLIC_PORT": "8080",
                "TARANTINO_CONSUL": "http://consul:8500",
            }
        )
        ep_toggles = subprocess.run(
            [sh, str(GATEWAY_DIR / "entrypoint.sh")], env=env_toggles, capture_output=True, text=True
        )
        assert_eq(ep_toggles.returncode, 0, f"entrypoint.sh toggles failed: {ep_toggles.stderr}")
        assert_eq((conf_dir / "public-listen.conf").read_text(encoding="utf-8").strip(), "listen 8080;", "custom public port")
        assert_eq(
            (conf_dir / "public-retry.conf").read_text(encoding="utf-8").strip(),
            "proxy_next_upstream off;",
            "retry off directive",
        )
        calls = log_file.read_text(encoding="utf-8")
        assert_true("ct routing=liveness consul=http://consul:8500" in calls, f"ct env mismatch: {calls}")

        for bad_var, bad_val in (
            ("TARANTINO_ROUTING", "invalid"),
            ("TARANTINO_GATEWAY_RETRY", "maybe"),
            ("TARANTINO_PUBLIC_PORT", "0"),
            ("TARANTINO_PUBLIC_PORT", "70000"),
            ("TARANTINO_PUBLIC_PORT", "abc"),
        ):
            bad_env = env.copy()
            bad_env[bad_var] = bad_val
            bad_res = subprocess.run([sh, str(GATEWAY_DIR / "entrypoint.sh")], env=bad_env, capture_output=True, text=True)
            assert_true(bad_res.returncode != 0, f"entrypoint.sh must reject {bad_var}={bad_val}")

        consul_env = os.environ.copy()
        consul_env.update(
            {
                "TARANTINO_CONSUL_BIN": fake_consul.as_posix(),
                "TARANTINO_CONSUL_CONFIG_DIR": CONSUL_DIR.as_posix(),
                "TARANTINO_CONSUL_ROLE": "server",
                "TARANTINO_NODE": "n1",
                "TARANTINO_ADVERTISE_HOST": "10.0.0.11",
                "TARANTINO_CONSUL_JOIN": "10.0.0.11,10.0.0.12,10.0.0.13",
            }
        )
        c_server = subprocess.run([sh, str(CONSUL_DIR / "start-consul.sh")], env=consul_env, capture_output=True, text=True)
        assert_eq(c_server.returncode, 0, f"start-consul.sh server failed: {c_server.stderr}")
        calls = log_file.read_text(encoding="utf-8")
        assert_true(
            "-node=n1 -bind=10.0.0.11 -advertise=10.0.0.11 -retry-join=10.0.0.11 -retry-join=10.0.0.12 -retry-join=10.0.0.13"
            in calls,
            f"unexpected server args: {calls}",
        )

        client_no_join = consul_env.copy()
        client_no_join["TARANTINO_CONSUL_ROLE"] = "client"
        client_no_join.pop("TARANTINO_CONSUL_JOIN", None)
        c_fail = subprocess.run([sh, str(CONSUL_DIR / "start-consul.sh")], env=client_no_join, capture_output=True, text=True)
        assert_true(c_fail.returncode != 0, "start-consul.sh must require TARANTINO_CONSUL_JOIN for client")

        client_bootstrap = consul_env.copy()
        client_bootstrap["TARANTINO_CONSUL_ROLE"] = "client"
        client_bootstrap["TARANTINO_CONSUL_BOOTSTRAP_EXPECT"] = "1"
        c_fail2 = subprocess.run(
            [sh, str(CONSUL_DIR / "start-consul.sh")], env=client_bootstrap, capture_output=True, text=True
        )
        assert_true(c_fail2.returncode != 0, "start-consul.sh must reject bootstrap_expect on client")


def check_ci_workflow() -> None:
    ci = CI_FILE.read_text(encoding="utf-8")
    assert_true(
        "find scripts cluster -name '*.sh' -print0 | xargs -0 docker run --rm -v \"$PWD:/mnt\" -w /mnt koalaman/shellcheck:v0.11.0 --severity=error"
        in ci,
        "ci.yml ShellCheck step must scan both scripts and cluster",
    )


def main() -> int:
    checks = [
        ("Consul configs and service templates", check_consul_configs),
        ("Gateway Dockerfile and consul-template.hcl", check_dockerfile_and_hcl),
        ("Gateway upstreams.ctmpl template and renders", check_upstreams_template),
        ("Gateway nginx.conf directives, JSON logs, and Problem Details", check_nginx_conf),
        ("POSIX shell scripts syntax and runtime behavior", check_shell_scripts),
        ("CI workflow ShellCheck integration", check_ci_workflow),
    ]
    for label, fn in checks:
        fn()
        print(f"PASS: {label}")
    print(f"ALL {len(checks)} CHECKS PASSED")
    return 0


if __name__ == "__main__":
    sys.exit(main())
