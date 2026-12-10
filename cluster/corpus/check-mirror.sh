#!/bin/sh
set -eu

readonly SHOWN=20

mirror=$1
checksums=$(cd "$(dirname "$2")" && pwd)/$(basename "$2")
name=$(basename "$checksums")

listed() {
    cut -d ' ' -f 1 "$checksums"
}

differing() (
    cd "$mirror"
    sed 's|^\([0-9]*\) \(.*\)$|\2  \1/pg\1.txt|' "$checksums" | sha256sum -c 2>/dev/null | sed -n 's|/.*: FAILED$||p'
)

unlisted() {
    find "$mirror" -mindepth 1 -maxdepth 1 -type d | sed 's|.*/||' | grep -E '^[1-9][0-9]*$' | grep -vxF "$(listed)" || true
}

report() {
    if [ -n "$2" ]; then
        echo "$(echo "$2" | wc -l) $1, such as: $(echo "$2" | head -n "$SHOWN" | tr '\n' ' ')"
        return 1
    fi
}

status=0
report "books differ from $name or are missing" "$(differing)" || status=1
report "books are in the mirror but not in $name" "$(unlisted)" || status=1
if [ "$status" -eq 0 ]; then
    echo "$(listed | wc -l) books match $name"
fi
exit "$status"
