#!/bin/bash
# Builds the installable app. Needs a JDK, Ubuntu's aapt, dalvik-exchange, zipalign and apksigner, and two android-all jars in lib/ (see README.md).
# usage: build.sh <web timer folder with index.html and fonts/> <keystore> <password file> <out.apk>
set -euo pipefail
cd "$(dirname "$0")"; WEB=$1 KEY=$2 PASS=$3 APK=$4
python3 pack.py
python3 - "$WEB" assets/index.html <<'P'
# The page is the web timer itself, with the two font files put inside it.
import base64,json,re,sys
web,out=sys.argv[1:];s=open(web+'/index.html',encoding='utf-8').read()
s,n=re.subn(r'<link rel="preload"[^>]*>\n?','',s);assert n==1
s,n=re.subn(r'url\((fonts/[\w.-]+)\)',lambda m:'url(data:font/woff2;base64,'+base64.b64encode(open(web+'/'+m[1],'rb').read()).decode()+')',s);assert n==2
b=json.load(open('bells/bells.json'));sets=list(dict.fromkeys(x['set'] for x in b));assert len({x['name'] for x in b})==len(b)==len({x['file'] for x in b})
b.sort(key=lambda x:(sets.index(x['set']),x['hz']))
a='const APP_BELLS=[];';assert s.count(a)==1
s=s.replace(a,'const APP_BELLS='+json.dumps([[x['file'],x['name'],x['hz'],'',x['set']] for x in b],ensure_ascii=False,separators=(',',':'))+';')
open(out,'w',encoding='utf-8').write(s)
P
rm -rf gen out; mkdir -p gen out/classes "$(dirname "$APK")"
aapt package -f -m -J gen -M AndroidManifest.xml -S res -A assets -0 flac -I lib/android12.jar -F out/app.apk
javac -nowarn --release 8 -cp lib/android16.jar -d out/classes $(find src gen -name '*.java')
dalvik-exchange --dex --min-sdk-version=26 --output=out/classes.dex out/classes
(cd out && aapt add app.apk classes.dex >/dev/null)
zipalign -f 4 out/app.apk out/aligned.apk
apksigner sign --ks "$KEY" --ks-pass "file:$PASS" --out "$APK" out/aligned.apk
# An update must have the same name and key as the installed app, and a higher number. Stop here if one is off.
info=$(aapt dump badging out/aligned.apk | head -1); id=$(sed "s/.* name='\([^']*\)'.*/\1/" <<<"$info"); code=$(sed "s/.*versionCode='\([0-9]*\)'.*/\1/" <<<"$info")
cert=$(apksigner verify --print-certs --min-sdk-version 29 "$APK" 2>/dev/null | sed -n 's/.*certificate SHA-256 digest: //p' | head -1)
read -r wantId wantCert lastCode < released.txt
[ "$id" = "$wantId" ] && [ "$cert" = "$wantCert" ] || { rm "$APK"; echo "STOP: name or key differs from the released app"; exit 1; }
[ "$code" -gt "$lastCode" ] || { rm "$APK"; echo "STOP: raise versionCode above $lastCode"; exit 1; }
echo "Update check: $id, version $code replaces $lastCode, same key"
apksigner verify --verbose --min-sdk-version 29 "$APK" | grep -v "^WARNING" | head -8
