#!/bin/sh
# The whole check: builds both APKs, runs the tests and lint, all offline from a clean copy. Ends with VERIFIED, or fails.
# Leaves unsigned APKs and the lint report in out/; sign.sh signs them.
set -eu
cd "$(dirname "$0")"
mkdir -p out
toolchain/run.sh 'sh toolchain/tests.sh' > out/tests.log 2>&1 & tests=$!
ok=1
toolchain/run.sh 'trap "cp app/build/reports/lint-results-release.txt /out/lint.txt" EXIT
  gradle --no-daemon --offline assembleDebug assembleRelease lintRelease
  cp app/build/outputs/apk/release/app-release-unsigned.apk /out/release-unsigned.apk
  cp app/build/outputs/apk/debug/app-debug.apk /out/debug-unsigned.apk' > out/build.log 2>&1 || ok=0
[ $ok = 1 ] || { grep -A12 "went wrong" out/build.log; echo "BUILD OR LINT FAILED"; }
wait $tests || { ok=0; tail -n 30 out/tests.log; echo "TESTS FAILED"; }
[ $ok = 1 ] || exit 1
grep "PASS$" out/tests.log
echo "$(grep -c "^ok " out/tests.log) checks passed; $(tail -n 1 out/lint.txt)"
echo VERIFIED
