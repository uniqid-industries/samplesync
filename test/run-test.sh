#!/bin/sh
# Tests the category rules and writing to an OpenSSH server set up like the MPC (root, no password). Offline.
set -eu
cd "$(dirname "$0")/.."
docker run --rm --platform linux/amd64 --network none -v "$PWD:/p:ro" samplesync-build sh -euc '
  U=/media/CARD/MPC-Sample/Samples/User
  mkdir -p "$U/SampleSync" "$U/Splice/Loops/FX" "$U/Export" /media/EMPTY /run/sshd /t
  printf 1 > "$U/SampleSync/loose.wav"; printf 2 > "$U/Splice/Loops/FX/old.wav"; printf 3 > "$U/Export/mix.wav"; printf 4 > "$U/mine.wav"
  passwd -d root >/dev/null; ssh-keygen -q -t ed25519 -N "" -f /t/key   # the only host key type on the MPC
  /usr/sbin/sshd -p 2222 -h /t/key -o PermitRootLogin=yes -o PermitEmptyPasswords=yes -o UsePAM=no
  CP=/usr/share/java/jsch.jar:/usr/share/java/bcprov.jar; S=/p/app/src/com/uniqidindustries/samplesync
  javac -encoding UTF-8 -cp $CP -d /t $S/Category.java $S/Hash.java $S/Ledger.java $S/MpcClient.java $S/MpcWriter.java $S/MpcKex.java $S/Problem.java $S/Resume.java $S/Spare.java $S/Source.java $S/Inbox.java $S/Origin.java $S/Origins.java /p/test/*.java /p/test/pkg/*.java
  java -cp /t:$CP RulesTest
  java -cp /t:$CP LedgerTest
  java -cp /t:$CP com.uniqidindustries.samplesync.KexTest
  java -cp /t:$CP com.uniqidindustries.samplesync.ProblemTest
  java -cp /t:$CP com.uniqidindustries.samplesync.ResumeTest
  LC_ALL=C.UTF-8 java -Dfile.encoding=UTF-8 -Dsun.jnu.encoding=UTF-8 -cp /t:$CP com.uniqidindustries.samplesync.InboxTest
  LC_ALL=C.UTF-8 java -Dfile.encoding=UTF-8 -Dsun.jnu.encoding=UTF-8 -cp /t:$CP com.uniqidindustries.samplesync.ReadTest
  LC_ALL=C.UTF-8 java -Dfile.encoding=UTF-8 -Dsun.jnu.encoding=UTF-8 -cp /t:$CP com.uniqidindustries.samplesync.WriterTest "$(cut -d" " -f2 /t/key.pub)"'
