#!/bin/sh
# Runs in the build image, in a copy of the project: the tests, against an OpenSSH server set up like the MPC (root, no password).
set -eu
U=/media/CARD/MPC-Sample/Samples/User
mkdir -p "$U/SampleSync" "$U/Splice/Loops/FX" "$U/Export" /media/EMPTY /run/sshd /t
printf 1 > "$U/SampleSync/loose.wav"; printf 2 > "$U/Splice/Loops/FX/old.wav"; printf 3 > "$U/Export/mix.wav"; printf 4 > "$U/mine.wav"
passwd -d root >/dev/null; ssh-keygen -q -t ed25519 -N "" -f /t/key   # the only host key type on the MPC
/usr/sbin/sshd -p 2222 -h /t/key -o PermitRootLogin=yes -o PermitEmptyPasswords=yes -o UsePAM=no
CP=$(find /gradle/caches/modules-2 -name "jsch-*.jar" -o -name "bcprov-jdk18on-$(sed -n 's/^bouncycastle = "\(.*\)"/\1/p' gradle/libs.versions.toml).jar" | paste -sd: -)
S=app/src/main/java/com/uniqidindustries/samplesync
javac -encoding UTF-8 -cp "$CP" -d /t $S/Category.java $S/Hash.java $S/Ledger.java $S/MpcClient.java $S/MpcWriter.java $S/MpcKex.java $S/Problem.java $S/Resume.java $S/Spare.java $S/Source.java $S/Inbox.java $S/Origin.java $S/Origins.java \
  $(find app/src/test/java -name "*.java")
for t in RulesTest LedgerTest; do java -cp "/t:$CP" $t; done
for t in KexTest ProblemTest ResumeTest InboxTest ReadTest; do java -Dfile.encoding=UTF-8 -Dsun.jnu.encoding=UTF-8 -cp "/t:$CP" com.uniqidindustries.samplesync.$t; done
java -Dfile.encoding=UTF-8 -Dsun.jnu.encoding=UTF-8 -cp "/t:$CP" com.uniqidindustries.samplesync.WriterTest "$(cut -d" " -f2 /t/key.pub)"
