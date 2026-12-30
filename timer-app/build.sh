#!/bin/bash
# Builds the installable app. Needs a JDK, Ubuntu's aapt, dalvik-exchange, zipalign and (to sign) apksigner, and two android-all jars in lib/ (see README.md).
# usage: build.sh <page folder with index.html and fonts/> [<keystore> <password file> <out.apk>]
# Without a key it stops at out/aligned.apk, which is complete but not signed.
set -euo pipefail
cd "$(dirname "$0")"; WEB=$1
python3 pack.py
python3 - "$WEB" assets/index.html <<'P'
# The page, with the two font files put inside it.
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
rm -rf gen out; mkdir -p gen out/classes
aapt package -f -m -J gen -M AndroidManifest.xml -S res -A assets -0 flac -I lib/android12.jar -F out/app.apk
javac -nowarn --release 8 -cp lib/android16.jar -d out/classes $(find src gen -name '*.java')
dalvik-exchange --dex --min-sdk-version=26 --output=out/classes.dex out/classes
(cd out && aapt add app.apk classes.dex >/dev/null)
zipalign -f 4 out/app.apk out/aligned.apk
[ $# = 1 ] || ./sign.sh out/aligned.apk "$2" "$3" "$4"
