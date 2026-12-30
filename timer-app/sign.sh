#!/bin/bash
# Signs a built app and checks that phones will take it as an update of the released one.
# usage: sign.sh <aligned.apk> <keystore> <password file> <out.apk>
set -euo pipefail
cd "$(dirname "$0")"; IN=$1 KEY=$2 PASS=$3 APK=$4
mkdir -p "$(dirname "$APK")"
apksigner sign --ks "$KEY" --ks-pass "file:$PASS" --out "$APK" "$IN"
# An update must have the same name and key as the installed app. Stop here if one is off.
info=$(aapt dump badging "$IN" | head -1); id=$(sed "s/.* name='\([^']*\)'.*/\1/" <<<"$info"); code=$(sed "s/.*versionCode='\([0-9]*\)'.*/\1/" <<<"$info")
cert=$(apksigner verify --print-certs --min-sdk-version 29 "$APK" 2>/dev/null | sed -n 's/.*certificate SHA-256 digest: //p' | head -1)
read -r wantId wantCert < released.txt
[ "$id" = "$wantId" ] && [ "$cert" = "$wantCert" ] || { rm "$APK"; echo "STOP: name or key differs from the released app"; exit 1; }
echo "Update check: $id, version $code, same key"
apksigner verify --verbose --min-sdk-version 29 "$APK" | grep -v "^WARNING" | head -8
