#!/bin/bash
# Test the offline page from the exact assets packaged for Play. Run after tests/run.sh.
set -euo pipefail
cd "$(dirname "$0")/.."
classes=$(realpath "${1:?pass the same output directory as tests/run.sh}")
stage=$(mktemp -d "$classes/offline.XXXXXXXX")
trap 'rm -rf -- "$stage"' EXIT
python3 tools/offline.py "$stage"
cp -R tests libs "$stage/"
export LIMIT=${LIMIT:-150}
for name in play t_read t_write t_panel t_files t_fix t_random; do
    echo "$name.js"
    mkdir "$stage/$name"
    "$stage/tests/page.sh" "$classes" "$name.js" "$stage/$name"
done
