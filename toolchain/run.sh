#!/bin/sh
# Runs a command in the build image, without a network, on a copy of the files that git knows about: never keys/ or notes/.
# Needs the image from the README; --pull never, so nothing else by that name is fetched.
# Usage: toolchain/run.sh 'commands'. What they put in /out comes back in out/.
set -eu
cd "$(dirname "$0")/.."
IMAGE=${IMAGE:-samplesync-gradle:latest}
mkdir -p out
export COPYFILE_DISABLE=1
git ls-files -co --exclude-standard | while IFS= read -r f; do [ ! -f "$f" ] || printf '%s\n' "$f"; done \
 | tar -cf - -T - | docker run --rm -i --pull never --network none -v "$PWD/out:/out" "$IMAGE" sh -euc "mkdir /w && cd /w && tar -xf - 2>/dev/null
$1"
