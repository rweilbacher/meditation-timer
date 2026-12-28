#!/bin/bash
# Runs AppTest in a simulated Android 12 and 16. Build the app first (build.sh); needs Maven for the libraries.
set -euo pipefail
cd "$(dirname "$0")"; APP=$(cd .. && pwd); W=$PWD/work
mkdir -p "$W/dep" "$W/stubs" "$W/classes/com/android/tools"
[ -d "$W/jars" ] || mvn -q dependency:copy-dependencies -DoutputDirectory="$W/jars"
ln -sf "$APP/lib/android12.jar" "$W/dep/android-all-12-robolectric-7732740.jar"
ln -sf "$APP/lib/android16.jar" "$W/dep/android-all-16-robolectric-13921718.jar"
LIBS=$(find "$W/jars" -name '*.jar' | sort | tr '\n' ':')$APP/lib/android16.jar
printf 'android_merged_manifest=%s\nandroid_merged_assets=%s\nandroid_resource_apk=%s\nandroid_custom_package=app.bowl.timer\n' "$APP/AndroidManifest.xml" "$APP/assets" "$APP/out/app.apk" > "$W/classes/com/android/tools/test_config.properties"
javac -nowarn -d "$W/stubs" -cp "$LIBS" $(find stub -name '*.java')
javac -nowarn -d "$W/classes" -cp "$W/stubs:$LIBS" $(find "$APP/src" "$APP/gen" -name '*.java') AppTest.java
opens=(); for p in io lang util net nio; do opens+=(--add-opens "java.base/java.$p=ALL-UNNAMED"); done
run(){ mkdir -p "$W/sdk$1"; echo "sdk=$1" > "$W/sdk$1/robolectric.properties"
 java "${opens[@]}" -Dapp.dir="$APP" -Drobolectric.offline=true -Drobolectric.dependency.dir="$W/dep" -Drobolectric.usePreinstrumentedJars=false -cp "$W/sdk$1:$W/classes:$W/stubs:$LIBS" org.junit.runner.JUnitCore app.bowl.timer.AppTest > "$W/out$1.txt" 2>&1 || { echo "Android API $1: FAILED, see $W/out$1.txt"; return 1; }
 echo "Android API $1: $(grep '^OK' "$W/out$1.txt")"; }
run 31 & a=$!; run 36 & b=$!; r=0; wait $a || r=1; wait $b || r=1; exit $r
