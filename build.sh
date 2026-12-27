#!/bin/sh
# Builds out/samplesync.apk offline (--network none). First, once:
#   docker build --platform linux/amd64 -t samplesync-build toolchain/
set -eu
cd "$(dirname "$0")"
mkdir -p out keys
APP=${APP:-app} NAME=${NAME:-samplesync}
docker run --rm --platform linux/amd64 --network none \
  -e NAME="$NAME" -e AAPT_EXTRA="${AAPT_EXTRA:-}" -v "$PWD/$APP:/app:ro" -v "$PWD/LICENSE:/assets/LICENSE:ro" \
  -v "$PWD/THIRD_PARTY_NOTICES.md:/assets/THIRD_PARTY_NOTICES.md:ro" -v "$PWD/out:/out" -v "$PWD/keys:/keys" samplesync-build sh -euc '
  BT=/sdk/build-tools; W=$(mktemp -d); mkdir "$W/cls" "$W/dex"
  JSCH=/usr/share/java/jsch.jar; BC=/usr/share/java/bcprov.jar
  $BT/aapt2 compile --dir /app/res -o "$W/res.zip"
  $BT/aapt2 link $AAPT_EXTRA -A /assets -o "$W/a.apk" --java "$W/gen" -I /sdk/android.jar --manifest /app/AndroidManifest.xml "$W/res.zip"
  javac -encoding UTF-8 -nowarn -Xlint:-options -source 8 -target 8 -bootclasspath /sdk/android.jar:$BT/core-lambda-stubs.jar -cp $JSCH:$BC \
    -d "$W/cls" $(find /app/src "$W/gen" -name "*.java")
  # R8 only drops unused Bouncy Castle classes; our code and JSch stay whole and readable.
  printf "%s\n" "-dontobfuscate" "-dontoptimize" "-dontwarn **" "-keep class com.jcraft.** { *; }" "-keep class com.uniqidindustries.** { *; }" > "$W/r8.pro"
  java -cp $BT/lib/d8.jar com.android.tools.r8.R8 --release --min-api 35 --lib /sdk/android.jar --pg-conf "$W/r8.pro" \
    --output "$W/dex" $(find "$W/cls" -name "*.class") $JSCH $BC > "$W/r8.log" 2>&1 || { tail -n 30 "$W/r8.log"; exit 1; }
  (cd "$W/dex" && zip -q "$W/a.apk" classes*.dex)
  $BT/zipalign -f 4 "$W/a.apk" "$W/b.apk"
  if [ ! -f /keys/app.p12 ]; then
    umask 077; head -c 24 /dev/urandom | base64 > /keys/pass
    keytool -genkeypair -keystore /keys/app.p12 -storetype PKCS12 -storepass:file /keys/pass \
      -alias app -keyalg EC -groupname secp256r1 -validity 10000 -dname "CN=SampleSync" 2>/dev/null
  fi
  $BT/apksigner sign --ks /keys/app.p12 --ks-pass file:/keys/pass --out /out/$NAME.apk "$W/b.apk"
  $BT/apksigner verify --print-certs /out/$NAME.apk
  $BT/aapt2 dump badging /out/$NAME.apk | grep -E "^package|permission|Sdk"
  unzip -l /out/$NAME.apk'
shasum -a 256 "out/$NAME.apk"
