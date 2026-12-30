# Meditation timer for Android

- `src/` the app: `Player` plays a sit in a foreground service, `Score` works out the sound, `Store` keeps the files and backups, `MainActivity` shows the page, `Updater` installs updates.
- `web/` the page. `build.sh` puts it and its fonts into `assets/index.html`, which is therefore not edited by hand.
- `assets/bells/*.flac` the bells, compressed without loss. `Flac.java` unpacks them on the phone, once per sit.
- `bells/bells.json` lists the bells (file, name, pitch, group). `build.sh` puts that list into the page, and stops if it doesn't match the files.
- `bells/*.pcm` the uncompressed bells, not in the repository. `unpack.py` makes them from the FLAC files; `pack.py`, which `build.sh` runs, goes the other way and checks that nothing is lost.
- `released.txt` app name and key fingerprint of the released app.
- `test/` runs the service, files and screen in a simulated Android (Robolectric 4.16, with small stand-ins in `test/stub` for androidx.test classes).

## Building

1. On Ubuntu: `apt install aapt apksigner zipalign dalvik-exchange ffmpeg python3` and a JDK. dalvik-exchange takes Java 8 without lambdas.
2. `./get-libs.sh` gets two Android libraries, about 350 MB.
3. Once after cloning: `python3 unpack.py`
4. `./build.sh web signing/key.p12 signing/password.txt dist/timer.apk`

Without the last three arguments it builds everything but does not sign, and needs no key. Otherwise `sign.sh` signs the result and stops if the app name or the key would keep a phone from accepting it as an update.

The signing key is not in the repository. To build with a key of your own, put its SHA-256 fingerprint (lowercase, no colons) into `released.txt`. That app can't update one signed with the original key, only replace it after uninstalling.

## Releasing an update

Raise `versionCode` and `versionName` in `AndroidManifest.xml` and get that into the default branch. GitHub does the rest (`.github/workflows/build.yml`): it builds and tests every push to any branch, and on the default branch it signs and publishes a version whose `versionCode` is higher than the published one, as a release with the APK and `update.json`. If the version was not raised, nothing is published.

In the app, Update now in Settings (`Updater.java`) reads `update.json` from the newest release, downloads the APK and hands it to Android, which asks before it installs. The app goes online only when that button is tapped. If the repository moves, change the address in `Updater.java`.

For signing, the repository needs the Actions secret `SIGNING_KEY`: one line with the password, a space, and the key file in base64. This prints it: `echo "$(cat signing/password.txt) $(base64 -w0 signing/key.p12)"`.

Never replace the original signing key: without it the app can only be removed and installed again. Never commit it either.

## Testing

Build first, then `test/run.sh`. It needs Maven and takes a minute or two. Run it with nothing else going on: some tests wait a fixed half second for sound and fail on a busy machine.

## Changing the bells

`python3 ../bell-kit/bells.py --pcm --out DIR` renders them in the format the app takes. Copy the ones you want into `bells/` and list them in `bells/bells.json`. To remove a bell, also delete its `.pcm` and add its pitch to `GONE` in the page, so whoever chose it gets the closest one.
