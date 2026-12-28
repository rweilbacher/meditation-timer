# Timer

A meditation timer with singing bowl bells: an Android app, a web version, and the tools that make the bells. Every bell is calculated. None contains a recording.

| Folder | What is in it |
| --- | --- |
| `timer-app/` | The Android app. Its page is `timer-app/web/`. [How to build it](timer-app/README.md) |
| `timer/site/` | The web timer as a static page. An older version of the app's page, with its own set of mono bells |
| `timer/bells2.py` | The web timer's first bells, the starting point for `bowl-tool/` |
| `bell-kit/` | `bells.py` generates all 26 bells in the app. `study.py` takes a bell recording apart into its tones |
| `bowl-tool/` | A page for designing a bowl by ear, and `render.mjs`, which turns a saved recipe into an MP3 for the web timer. `chakras.json` holds recipes |

## Trying it

- Web timer: `python3 -m http.server -d timer/site`, then open http://localhost:8000
- Bells: `pip install numpy scipy`, then `python3 bell-kit/bells.py dusk cedar` writes WAV files to `bells-out/`

## Not in this repository

The key and password that sign app updates, the built APKs, and the uncompressed bells, which `timer-app/unpack.py` restores exactly.

The font Alegreya Sans is under the SIL Open Font License, see `OFL.txt` next to the font files.
