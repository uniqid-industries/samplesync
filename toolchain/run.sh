#!/bin/sh
# Runs a command in the build image, without a network, on a copy of the files that git knows about: never keys/ or notes/.
# Usage: toolchain/run.sh 'commands'. What they put in /out comes back in out/.
set -eu
cd "$(dirname "$0")/.."
IMAGE=${IMAGE:-samplesync-gradle:latest}
docker image inspect "$IMAGE" >/dev/null 2>&1 || { echo "Make the build image first, see the README." >&2; exit 1; }
mkdir -p out
export COPYFILE_DISABLE=1
git ls-files -co --exclude-standard | while IFS= read -r f; do [ ! -f "$f" ] || printf '%s\n' "$f"; done \
 | tar -cf - -T - | docker run --rm -i --network none -v "$PWD/out:/out" "$IMAGE" sh -euc "mkdir /w && cd /w && tar -xf - 2>/dev/null
$1"
