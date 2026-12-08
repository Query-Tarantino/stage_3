#!/bin/sh
set -u

operator=$1
marker=$2

for command in docker gunzip tar ip awk nproc df; do
    command -v "$command" >/dev/null 2>&1 || echo "missing=$command"
done
df --output=size,avail / >/dev/null 2>&1 || echo "missing=df --output, from GNU coreutils"
if docker info >/dev/null 2>&1; then
    echo "docker=yes"
    if docker info --format '{{.SecurityOptions}}' | grep -q rootless; then
        echo "rootless=yes"
    else
        echo "rootless=no"
    fi
    echo "free_kib=$(df -Pk "$(docker info --format '{{.DockerRootDir}}')" | awk 'NR == 2 { print $4 }')"
    echo "compose=$(docker compose version --short 2>/dev/null)"
else
    echo "docker=no"
fi
echo "os=$(sed -n 's/^PRETTY_NAME=//p' /etc/os-release 2>/dev/null | tr -d '"')"
echo "cpu=$(awk -F ': ' '/^model name/ { print $2; exit }' /proc/cpuinfo)"
echo "cores=$(nproc)"
echo "ram_kib=$(awk '/^MemTotal:/ { print $2 }' /proc/meminfo)"
echo "unprivileged_port_start=$(cat /proc/sys/net/ipv4/ip_unprivileged_port_start 2>/dev/null || echo 1024)"
echo "interface=$(ip -4 route get "$operator" 2>/dev/null | sed -n 's/.* dev \([^ ]*\).*/\1/p' | head -n 1)"
mkdir -p "$HOME/tarantino" && touch "$HOME/tarantino/.home-$marker"
