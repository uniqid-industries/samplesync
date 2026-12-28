#!/bin/sh
# After toolchain/update-deps.sh: checks who signed each file in gradle/verification-metadata.xml, and writes that to gradle/signers.txt.
# In a review, look at what changed there: a new signer for a library that was here before needs an explanation.
# Also compares the files from Maven Central with Google's own mirror of it. Runs no plugins, only curl, gpg and sha256sum.
set -eu
cd "$(dirname "$0")/.."
tar -cf - gradle/verification-metadata.xml | docker run --pull never --rm -i -v samplesync-downloads:/gradle:ro samplesync-base:latest sh -euc '
  mkdir /w && cd /w && tar -xf - 2>/dev/null; mkdir asc asc2 mirror; export GNUPGHOME=/w/gpg; mkdir -m 700 gpg
  # group name version file sha256
  sed -n "s/.*<component group=\"\([^\"]*\)\" name=\"\([^\"]*\)\" version=\"\([^\"]*\)\".*/C \1 \2 \3/p; s/.*<artifact name=\"\([^\"]*\)\".*/A \1/p; s/.*<sha256 value=\"\([^\"]*\)\".*/S \1/p" gradle/verification-metadata.xml \
    | awk "\$1==\"C\"{c=\$2\" \"\$3\" \"\$4} \$1==\"A\"{a=\$2} \$1==\"S\"{print c,a,\$2}" > all
  google() { case $1 in androidx.*|com.android|com.android.*|com.google.testing.platform) return 0;; *) return 1;; esac; }
  i=0; while read -r g n v f h; do
    i=$((i+1)); path=$(echo "$g" | tr . /)/$n/$v/$f
    if google "$g"; then b=https://dl.google.com/dl/android/maven2; else b=https://repo1.maven.org/maven2; printf "url=https://maven-central.storage-download.googleapis.com/maven2/%s\noutput=mirror/%s\n" "$path" $i >> m.cfg; fi
    printf "url=%s/%s.asc\noutput=asc/%s\n" $b "$path" $i >> a.cfg
    # Some files are listed under a shorter name than the one they are published under.
    full=$n-$v.${f##*.}; [ "$f" = "$full" ] || printf "url=%s/%s.asc\noutput=asc2/%s\n" $b "${path%/*}/$full" $i >> b.cfg
  done < all
  curl -sfL -Z --parallel-max 40 --retry 3 --max-time 100 -K a.cfg || true
  [ ! -f b.cfg ] || curl -sfL -Z --parallel-max 40 --retry 3 --max-time 100 -K b.cfg || true
  for a in asc2/*; do [ ! -s "$a" ] || [ -s "asc/${a#asc2/}" ] || cp "$a" "asc/${a#asc2/}"; done
  curl -sfL -Z --parallel-max 40 --retry 3 --max-time 100 -K m.cfg || true
  for a in asc/*; do gpg --list-packets "$a" 2>/dev/null | sed -n "s/.*issuer fpr v4 \([0-9A-F]*\).*/\1/p; s/.*keyid \([0-9A-F]*\)$/\1/p" | awk "{print length(\$0), \$0}" | sort -rn | head -1 | cut -d" " -f2; done | sort -u > ids
  mkdir k; while read -r id; do printf "url=https://keyserver.ubuntu.com/pks/lookup?op=get&options=mr&search=0x%s\noutput=k/%s\n" $id $id; done < ids > k.cfg
  curl -sfL -Z --parallel-max 8 --retry 3 --max-time 60 -K k.cfg || true
  for k in k/*; do gpg --batch -q --import "$k" 2>/dev/null || true; done
  find /gradle/caches/modules-2/files-2.1 -type f | xargs sha256sum > have
  i=0; while read -r g n v f h; do
    i=$((i+1)); file=$(awk -v h=$h "\$1==h{print \$2; exit}" have); s=UNSIGNED
    [ -n "$file" ] || s=NOT-DOWNLOADED
    if [ -n "$file" ] && [ -s asc/$i ]; then
      out=$(gpg --batch --status-fd 1 --verify asc/$i "$file" 2>/dev/null || true)
      case $out in *" VALIDSIG "*) s=$(echo "$out" | sed -n "s/.* VALIDSIG .* \([0-9A-F]*\)$/\1/p" | head -1);; *BADSIG*) s=BAD-SIGNATURE;; *NO_PUBKEY*) s="NO-KEY-$(echo "$out" | sed -n "s/.*NO_PUBKEY \([0-9A-F]*\).*/\1/p" | head -1)";; *) s=UNCHECKED;; esac
    fi
    m=google; google "$g" || { if [ ! -f mirror/$i ]; then m=not-on-mirror; else
      # A download that was cut off looks the same as another file, so those get a second try.
      [ "$(sha256sum < mirror/$i | cut -d" " -f1)" = $h ] || curl -sfL --retry 3 --max-time 100 -o mirror/$i "https://maven-central.storage-download.googleapis.com/maven2/$(echo "$g" | tr . /)/$n/$v/$f" || true
      if [ "$(sha256sum < mirror/$i | cut -d" " -f1)" = $h ]; then m=mirror-same; else m=MIRROR-DIFFERS; echo "DIFFERS FROM THE MIRROR: $g:$n:$v $f" >&2; touch differs; fi; fi; }
    echo "$g:$n:$v $f $s $m"
  done < all | sort > result
  { echo "# Who signed each file; made by toolchain/check-deps.sh. The names are what the keys say."; awk "{print \$3}" result | sort -u | while read -r k; do case $k in *-*|UN*) ;; *) echo "# $k $(gpg --batch --with-colons --list-keys $k 2>/dev/null | awk -F: "\$1==\"uid\"{print \$10; exit}" | sed "s, *<[^>]*>,,g")";; esac; done; awk "{print \$1, \$2, \$3}" result; } > signers.txt
  awk "{print \$4}" result | sort | uniq -c >&2; awk "{k=\$3; sub(/^NO-KEY.*/,\"NO-KEY\",k); if (k ~ /^[0-9A-F]+$/) k=\"signature ok\"; print k}" result | sort | uniq -c >&2
  [ ! -f differs ] || exit 1
  cat signers.txt' > out/signers.txt
mv out/signers.txt gradle/signers.txt
if grep -E ' (BAD-SIGNATURE|NOT-DOWNLOADED|UNCHECKED)$' gradle/signers.txt; then echo "NOT OK" >&2; exit 1; fi
