#!/bin/sh
# Only after changing a version: records the locks and checksums of everything a build uses.
# This is the one step that runs plugins with a network. It gets the build files and nothing else: no keys, no app, no home folder.
# It trusts what it downloads, so run toolchain/check-deps.sh afterwards and review `git diff gradle/ '*lockfile'`.
set -eu
# The downloads stay in the Docker volume samplesync-downloads for check-deps.sh; builds never use it. It starts empty: Gradle leaves out some
# files when it has them already.
cd "$(dirname "$0")/.."
docker build -q --target base -t samplesync-base -f toolchain/Dockerfile .
mkdir -p out
docker volume rm -f samplesync-downloads >/dev/null
rm -f gradle/verification-metadata.xml
export COPYFILE_DISABLE=1
FILES="settings.gradle.kts build.gradle.kts gradle.properties gradle app/build.gradle.kts app/proguard-rules.pro LICENSE THIRD_PARTY_NOTICES.md"
tar -cf - $FILES -C toolchain/stub app | docker run --pull never --rm -i -v samplesync-downloads:/gradle samplesync-base:latest sh -euc '
  mkdir /w && cd /w && tar -xf - 2>/dev/null
  gradle --no-daemon --write-locks --write-verification-metadata sha256 \
    assembleDebug assembleRelease lintRelease testDebugUnitTest >&2
  tar -cf - gradle/verification-metadata.xml $(find . -name "*gradle.lockfile" | sed "s|^\./||")' > out/deps.tar
tar -xf out/deps.tar && rm out/deps.tar
