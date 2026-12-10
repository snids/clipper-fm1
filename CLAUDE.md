# Instructions for Claude sessions

Work on `main`: commit and push there, no other branches (the user pulls `main` into Android Studio).

This repository is the Clipper firmware for the M-Vave FM-1, being ported to an Android tablet synth app.

- **Read `NOTES.md` first**: open bugs, ideas, the testing checklist, the port plan and what is done.
- **Follow `ANDROID_PORT_BLUEPRINT.md`**: how FM-1 firmwares are ported (phases, architecture, pitfalls, the Android
  project template, the UI pattern, how to work with the user).
- Before new work, fetch the session's branch: another session may have pushed (fast-forward first).

Where things are (as the port is built):

| Path | What |
| --- | --- |
| `firmware/src/` | the firmware's own sources (`felucca.c` is the FM-1's single compilation unit). Change them only with `#ifndef` hooks whose default is the FM-1 behaviour. |
| `firmware/port/` | the port's core: `clipper_core.c` (one compilation unit including the firmware), `clipper_core.h` (the C interface), `gen/` (generated tables, committed) |
| `tests/port/` | the desktop test tool for the core (`check`, `threads`, `midi`) |
| `tests/run_tests.sh` | the firmware's host tests (`HOST_ONLY=1` without the JieLi toolchain); the port's checks are added here |
| `android/` | the Android Studio project |

Rules:

- The FM-1 build and its host tests must stay unchanged by the port (`tests/golden.txt` hashes included).
- Kotlin and Gradle cannot be compiled in the cloud session: say so, and expect the user to paste build errors.
- Keep the firmware's licence files and headers (GPL-3.0-only; msfa Apache-2.0).
