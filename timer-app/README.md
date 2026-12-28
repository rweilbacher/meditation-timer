# Meditation timer for Android

- `src/` the app: `Player` plays a sit in a foreground service, `Score` works out the sound, `Store` keeps the files and backups, `MainActivity` shows the page.
- `web/` the page. `build.sh` puts it and its fonts into `assets/index.html`, which is therefore not edited by hand.
- `assets/bells/*.flac` the bells, compressed without loss. `Flac.java` unpacks them on the phone, once per sit.
- `bells/bells.json` lists the bells (file, name, pitch, group). `build.sh` puts that list into the page, and stops if it doesn't match the files.
- `bells/*.pcm` the uncompressed bells, not in the repository. `unpack.py` makes them from the FLAC files; `pack.py`, which `build.sh` runs, goes the other way and checks that nothing is lost.
- `released.txt` app name, key fingerprint and `versionCode` of the last released version.
- `test/` runs the service, files and screen in a simulated Android (Robolectric 4.16, with small stand-ins in `test/stub` for androidx.test classes).

## Building

1. On Ubuntu: `apt install aapt apksigner zipalign dalvik-exchange ffmpeg python3` and a JDK. dalvik-exchange takes Java 8 without lambdas.
2. Get two Android libraries, about 350 MB:
   ```
   mkdir -p lib; M=https://repo1.maven.org/maven2/org/robolectric/android-all
   curl -fLo lib/android12.jar $M/12-robolectric-7732740/android-all-12-robolectric-7732740.jar
   curl -fLo lib/android16.jar $M/16-robolectric-13921718/android-all-16-robolectric-13921718.jar
   ```
3. Once after cloning: `python3 unpack.py`
4. `./build.sh web signing/key.p12 signing/password.txt dist/timer.apk`

`build.sh` stops if the app name, the key or the version number would keep a phone from accepting the result as an update. So `versionCode` in `AndroidManifest.xml` must be higher than the number in `released.txt`.

The signing key is not in the repository. To build with a key of your own, put its SHA-256 fingerprint (lowercase, no colons) into `released.txt`. That app can't update one signed with the original key, only replace it after uninstalling.

## Releasing an update

Raise `versionCode` and `versionName`, build, then put the new number in `released.txt`. Never replace the original signing key: without it the app can only be removed and installed again. Never commit it either.

## Testing

Build first, then `test/run.sh`. It needs Maven and takes a minute or two. Run it with nothing else going on: some tests wait a fixed half second for sound and fail on a busy machine.

## Changing the bells

`python3 ../bell-kit/bells.py --pcm --out DIR` renders them in the format the app takes. Copy the ones you want into `bells/` and list them in `bells/bells.json`. To remove a bell, also delete its `.pcm` and add its pitch to `GONE` in the page, so whoever chose it gets the closest one.
