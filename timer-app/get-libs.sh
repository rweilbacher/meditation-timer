#!/bin/bash
# Gets the two Android libraries that build.sh and the tests need, about 350 MB, unless they are already there.
set -euo pipefail
cd "$(dirname "$0")"; mkdir -p lib
get(){ [ -f "lib/$1" ] || { curl -fsSL --retry 5 --retry-all-errors -o "lib/$1.part" "https://repo1.maven.org/maven2/org/robolectric/android-all/$2/android-all-$2.jar" && mv "lib/$1.part" "lib/$1"; }; }
get android12.jar 12-robolectric-7732740
get android16.jar 16-robolectric-13921718
