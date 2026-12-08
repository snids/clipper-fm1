# Clipper for Android

The Clipper synth (the FM-1 firmware's 23 engines and 407 sounds) as an Android app for a tablet in landscape,
played over MIDI: by MidiSeq or another app on the tablet, or a USB or Bluetooth controller. Four strips, each a
whole Clipper instrument (engine, sound, voices, effects, arpeggiator) on its own MIDI channel (strip n on channel n
at first). The sound is the firmware's own code, compiled from `../firmware` (see `../firmware/port/README.md`).

**Phase 2 (now): a plain test screen** to hear it on the tablet. The real pages (faders, SOUND, MASTER · MONITOR,
PATCHES) come in phase 3.

## The test screen

- **Top bar:** VOLUME (the master volume) and ALL OFF.
- **Each strip:** its number, MIDI channel (CH OFF, CH 1 .. CH 16), a light that flashes when MIDI arrives on that
  channel, octave − / +; ENGINE (23) and SOUND (that engine's sounds); **BROWSE BY KIND**: every factory sound,
  grouped as on the FM-1 (BASS, KEYS, PAD ...), choosing engine and sound together; **HOLD C4** and **HOLD CHORD**
  (play while held, on the strip's channel and octave); LEVEL with its value; a meter and the voices sounding.
- **Status line:** the audio rate and burst size, the render load and its peak, voices sounding, voices shed for
  load, the MIDI controllers connected, the last MIDI message.

The setup (sounds, channels, octaves, levels, volume) is saved when the app goes to the background and comes back
at the next start.

## First time: get the project into Android Studio

1. Android Studio's Welcome screen: **Clone Repository**. URL: `https://github.com/snids/clipper-fm1`. Clone.
2. When it opens the top folder: the branch widget (bottom right or top left) → **Remote Branches** →
   `origin/claude/exciting-goldberg-ez29cc` → **Checkout**.
3. **File → Close Project**. On the Welcome screen: **Open**, and choose the `android` folder inside the clone (not
   the top folder). **Trust** it.
4. Let Gradle sync. Accept what it offers to install (the Android 37 platform, the NDK, CMake 3.22.1).
5. Connect the tablet over USB with USB debugging on, choose it in the device menu, press **▶ Run**.

The first build takes a few minutes: it compiles the firmware's C code for the tablet.

**Later updates:** **Git → Pull** (the same branch), then **▶ Run**.

**If the build fails:** copy the red text from the **Build** panel (the first error is the one that matters) and
paste it into the chat.

## Testing checklist (phase 2)

The same list is in `NOTES.md` at the top of the repository.

1. The app opens full screen, four strips side by side; the status line says audio at 48 kHz (or the tablet's
   rate) and the load.
2. HOLD C4 on each strip plays its default sound (1 HYBRID, 2 DIGITAL, 3 JUNO, 4 ACID); the meter moves; voices
   count up and down.
3. ENGINE: choose a few engines on a strip; each plays its first sound. SOUND: step through an engine's sounds.
4. BROWSE BY KIND: choose a sound from another engine; the strip's ENGINE and SOUND follow.
5. HOLD CHORD on all four strips at once (several fingers): note the **load** and **peak** in the status line, and
   whether it crackles. This decides the voice count (now 8 per strip, 16 at once).
6. A USB or Bluetooth MIDI keyboard: it shows in the status line; it plays the strip on its channel (the light
   flashes); program change and CC 0 (bank) pick sounds; pitch bend, mod wheel and sustain work.
7. MidiSeq: "Clipper Synth" appears as a MIDI device. Tracks on channels 1-4 play strips 1-4. With MidiSeq's clock
   running, arpeggiated sounds follow its tempo, and START / STOP.
8. Octave − / +: the notes move by octaves; a note held across a change still stops.
9. Two strips on the same channel: both play (a layer). CH OFF: the strip is silent to MIDI.
10. Switch to MidiSeq and back, and turn the screen off and on: the sound continues while MidiSeq plays it.
11. Close the app (swipe it away) and open it again: the strips have their sounds, channels and levels back.
12. Unplug and plug headphones (or a USB audio interface) while playing: the sound moves to the new output.

## What is where

| | |
| --- | --- |
| `app/src/main/cpp/CMakeLists.txt` | builds `native-lib.cpp` and the firmware's core (`../firmware/port`, straight from the repository) |
| `app/src/main/cpp/native-lib.cpp` | the audio stream (Oboe) and the calls Kotlin makes into the core |
| `ClipperBridge.kt` | those calls, as Kotlin sees them (which ones are slow, and must go through `Engine.post`) |
| `Engine.kt` | starts and stops the sound, saves the state, runs the slow calls on a thread of their own, ticks the core |
| `MidiSynthService.kt` | the synth as a MIDI device other apps can play ("Clipper Synth") |
| `MidiInputManager.kt`, `MidiParser.kt` | MIDI controllers, and turning MIDI bytes into messages (MIDI clock passed on) |
| `MidiMonitor.kt` | the MIDI coming in, for the screen |
| `MainActivity.kt`, `TestStrip.kt` | the test screen |
| `Params.kt` | what the screen reads: the sound catalogue, a strip's state |
| `Widgets.kt`, `Fader.kt` | buttons, menus and faders (from Tonitor) |

The engines run at 44.1 kHz, the FM-1's rate; Oboe converts that to the tablet's own rate.

## Not verified in the cloud session

Kotlin and Gradle cannot be compiled there. The C core is built and tested on a desktop (`tests/run_tests.sh`),
`native-lib.cpp` is checked against Oboe's headers, and `tests/port/jni_names.py` checks that every Kotlin call has
its JNI function. Everything else is first compiled on your machine.
