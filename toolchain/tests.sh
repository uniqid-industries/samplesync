#!/bin/sh
# Runs in the build image, in a copy of the project: the tests, with an OpenSSH server set up like the MPC (root, no password).
# TestCard makes the card. Extra arguments go to Gradle, such as --tests '*WriterTest'.
set -eu
mkdir -p /run/sshd /t
passwd -d root >/dev/null; ssh-keygen -q -t ed25519 -N "" -f /t/key   # the only host key type on the MPC
/usr/sbin/sshd -p 2222 -h /t/key -o PermitRootLogin=yes -o PermitEmptyPasswords=yes -o UsePAM=no
export MPC_HOST_KEY="$(cut -d" " -f2 /t/key.pub)"
status=0
gradle --no-daemon --offline testDebugUnitTest "$@" || status=$?
R=app/build/test-results/testDebugUnitTest
[ ! -d $R ] || { cat $R/*.xml | sed 's/^ *<system-out><!\[CDATA\[//' | grep '^ok   ' > /out/checks.txt; grep -hoE '<testsuite name="[^"]*" tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' $R/*.xml | sed 's/<testsuite name="com.uniqidindustries.samplesync.//; s/"//g'; }
exit $status
