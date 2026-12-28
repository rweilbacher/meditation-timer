# Timer

A meditation timer with singing bowl bells: an Android app and the tools that make the bells. Every bell is calculated. None contains a recording.

| Folder | What is in it |
| --- | --- |
| `timer-app/` | The Android app. Its page is `timer-app/web/`. [How to build it](timer-app/README.md) |
| `bell-kit/` | `bells.py` generates all 26 bells in the app. `study.py` takes a bell recording apart into its tones |
| `bowl-tool/` | A page for designing a bowl by ear, and `render.mjs`, which turns a saved recipe into an MP3. The bells of earlier versions came from it; `chakras.json` holds their recipes |

## Trying it

- Bowl tool: `python3 -m http.server -d bowl-tool/site`, then open http://localhost:8000
- Bells: `pip install numpy scipy`, then `python3 bell-kit/bells.py dusk cedar` writes WAV files to `bells-out/`

## Not in this repository

The key and password that sign app updates, the built APKs, and the uncompressed bells, which `timer-app/unpack.py` restores exactly.

The font Alegreya Sans is under the SIL Open Font License, see `OFL.txt` next to the font files.
