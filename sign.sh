#!/bin/sh
# Signs an APK from verify.sh with the key in keys/, offline, with nothing but Google's own tools: Gradle and its plugins never see the key.
# Usage: sh sign.sh           makes out/samplesync.apk
#        sh sign.sh debug     makes out/samplesync-debug.apk, which installs over the real app and uses its data
#        sh sign.sh new-key   makes the key, once; refuses when there is one
set -eu
cd "$(dirname "$0")"
KIND=${1:-release}
[ "$KIND" = new-key ] || [ -f keys/app.p12 ] || { echo "There is no key in keys/. An app signed with another key can't update the one on your phone. For a first key: sh sign.sh new-key" >&2; exit 1; }
if [ "$KIND" = new-key ]; then
  [ ! -e keys/app.p12 ] && [ ! -e keys/pass ] || { echo "There is a key already." >&2; exit 1; }
  mkdir -p keys
  docker run --pull never --rm --network none -v "$PWD/keys:/keys" samplesync-base:latest sh -euc '
    umask 077; head -c 24 /dev/urandom | base64 > /keys/pass
    keytool -genkeypair -keystore /keys/app.p12 -storetype PKCS12 -storepass:file /keys/pass \
      -alias app -keyalg EC -groupname secp256r1 -validity 10000 -dname "CN=SampleSync" 2>/dev/null'
  echo "Made a key in keys/. Keep a copy of that folder."
  exit
fi
case $KIND in release) TO=samplesync.apk;; debug) TO=samplesync-debug.apk;; *) echo "release, debug or new-key" >&2; exit 1;; esac
[ -f "out/$KIND-unsigned.apk" ] || { echo "Run verify.sh first." >&2; exit 1; }
docker run --pull never --rm --network none -v "$PWD/out:/out" -v "$PWD/keys:/keys" samplesync-base:latest sh -euc '
  BT=/sdk/build-tools/36.0.0
  $BT/zipalign -f 4 "/out/$0-unsigned.apk" /tmp/a.apk
  $BT/apksigner sign --v4-signing-enabled false --ks /keys/app.p12 --ks-pass file:/keys/pass --out "/out/$1" /tmp/a.apk
  $BT/apksigner verify --print-certs "/out/$1" | grep SHA-256
  $BT/aapt2 dump badging "/out/$1" | grep -E "^package|Sdk|permission"' "$KIND" "$TO"
shasum -a 256 "out/$TO"
