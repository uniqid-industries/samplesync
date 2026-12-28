#!/bin/sh
# The whole check: builds both APKs, runs the tests and lint, all offline from a clean copy. Ends with VERIFIED, or fails.
# Leaves unsigned APKs and the lint report in out/; sign.sh signs them.
set -eu
cd "$(dirname "$0")"
mkdir -p out
rm -f out/release-unsigned.apk out/debug-unsigned.apk # or sign.sh could sign those of an earlier build
toolchain/run.sh 'status=0
  sh toolchain/tests.sh assembleDebug assembleRelease lintRelease --continue || status=$?
  cp app/build/reports/lint-results-release.txt /out/lint.txt || true
  [ $status = 0 ] || exit $status
  cp app/build/outputs/apk/release/app-release-unsigned.apk /out/release-unsigned.apk
  cp app/build/outputs/apk/debug/app-debug.apk /out/debug-unsigned.apk' > out/build.log 2>&1 || {
  grep -E "FAILED|Error|^e: |went wrong" -A3 out/build.log | head -80; echo "FAILED, see out/build.log"; exit 1; }
grep " tests=" out/build.log
echo "$(wc -l < out/checks.txt | tr -d " ") checks passed; $(tail -n 1 out/lint.txt)"
echo VERIFIED
