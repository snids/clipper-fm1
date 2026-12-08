# Clipper for Android

The Clipper synth (the FM-1 firmware's 23 engines and 407 sounds) as an Android app for a tablet in landscape,
played over MIDI: by MidiSeq or another app on the tablet, or a USB or Bluetooth controller. Four strips, each a
whole Clipper instrument (engine, sound, voices, effects, arpeggiator) on its own MIDI channel (strip n on channel n
at first). The sound is the firmware's own code, compiled from `../firmware` (see `../firmware/port/README.md`).

## The screen

**Top bar:** the pages, VOLUME, ALL OFF.

**Page 1, STRIPS:** the four strips. Each has its number (tap it: the strip the SOUND and PATCHES pages show), MIDI
channel (CH OFF, CH 1-16) with a light that flashes when MIDI arrives on it, octave − / +; ENGINE (23) and SOUND
(that engine's sounds, ◀ ▶ to step); **SOUNDS BY KIND**: every factory sound grouped as on the FM-1 (BASS, KEYS,
PAD ...), choosing engine and sound together; **MUTE**, the arpeggiator (ARP: OFF, UP, DN ... TURNG) and its
**HOLD**; then eight faders: the four macros (BRITE TIMBR MOTN SPACE), two effects (**FX** switches between filter /
drive, chorus / delay sends, reverb send / insert mix), level and pan; a meter and the voices sounding. Centred
faders fill from the middle; double-tap a fader to reset it. The line above the faders names the fader under your
finger and its value.

**Page 2, SOUND:** the chosen strip (STRIP 1-4 at the top), in three parts:
- **VOICE:** the engine's own eight values, with its names (HYBRID's CUT RES FENV PTCH ...) and **RESET** (back to
  the sound's own values); the envelope; filter and voice (model, POLY / MONO / LEGATO / UNISON, glide, priority,
  detune, spread, vintage, mod wheel and pressure targets).
- **MOD:** LFO 1, LFO 2 and 3, envelope 2, and the modulation matrix: twelve slots, each a source, a destination and
  an amount.
- **ARP:** the arpeggiator (mode, rate, octaves, gate, swing, probability, hold, order, SPICE, DICE, loop).

**Page 3, EFFECTS:** the chosen strip's insert (type, A, B, C, mix), drive and sends (to the chorus, delay and
reverb); and the master effects all four strips share: delay, chorus, reverb, EQ, compressor, DJ filter, DUST.

**Page 4, MASTER · MONITOR:** volume, tempo and CLOCK (MIDI: MidiSeq's clock sets the tempo; INT: the TEMPO
setting), bend range; tuning (fine tune and A4 to match other instruments, and tunings such as just intonation or
maqam scales: they apply to every note played, from MidiSeq or a keyboard). The monitor: **AUDIO OUTPUT**
(AUTOMATIC, or a listed output: a USB audio interface, headphones, Bluetooth, the speaker; the choice is kept, and
used whenever that output is plugged in), the rate and burst, load and peak, voices; MIDI: controllers, the last
message, a light per channel, and the CCs a strip answers to.

**Page 5, PATCHES:** strip patches at the left: **SAVE STRIP n** saves the chosen strip's sound and settings under a
name; tap a name to load it onto the chosen strip (it keeps its MIDI channel, octave and mute). Setups at the right:
**SAVE SETUP** saves everything (the four strips with their channels and octaves, the master); tap a name to load it
(it asks first). Each can be renamed or deleted. **INITIALIZE** (it asks first) puts everything back to the start:
strips 1-4 HYBRID, DIGITAL, JUNO, ACID on channels 1-4, the master's defaults; saved patches and setups stay. They
are files in the app's own storage, so uninstalling the app removes them.

The setup is saved when the app goes to the background and comes back at the next start.

**Voices:** 8 per strip, all four strips at once (32). Your tablet measured 13 % load (15 % peak) with 16; the
heaviest engines (HYBRID, JUNO) cost about twice the average.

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

## Testing checklist (phase 3, second round)

The same list is in `NOTES.md` at the top of the repository. For anything that fails: what you did, what you
expected, what happened.

1. The new colours and the launcher icon (four interlocking rings); everything readable.
2. SOUND, VOICE: the ENGINE panel is wider with taller rows; its title names the engine; move a few values, then
   RESET: they go back to the sound's own (the envelope and the rest stay as they are).
3. SOUND has VOICE, MOD and ARP only; ARP's panel works as before.
4. EFFECTS: STRIP 1-4 switch the insert and sends; the insert types sound; the sends reach the delay, chorus and
   reverb; the master effects act.
5. MASTER · MONITOR: the master, tuning, monitor and MIDI columns; AUDIO OUTPUT lists the outputs.
6. PATCHES, INITIALIZE: it asks; everything goes back to the start (sounds, channels 1-4, octaves, volume, effects);
   saved patches are still listed.
7. The load and peak with all four strips holding big chords (32 voices), and any crackle.
8. At home: a MIDI keyboard; a USB audio interface chosen under AUDIO OUTPUT, unplugged and plugged back while
   playing.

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
| `MainActivity.kt` | the screen: the top bar, the four pages, and following the synth |
| `StripCard.kt`, `SoundPage.kt`, `EffectsPage.kt`, `MasterPage.kt`, `PatchPage.kt` | page 1's strips, pages 2 to 5 |
| `Controls.kt` | a control for any parameter, built from the core's list (fader or menu, readout) |
| `Params.kt` | what the screen reads: the sound catalogue, a strip's and the master's state, full names |
| `Outputs.kt` | the audio outputs, and the one chosen |
| `Patches.kt` | the saved patches and setups, as files |
| `Widgets.kt`, `Fader.kt` | buttons, menus and faders (from Tonitor) |

The engines run at 44.1 kHz, the FM-1's rate; Oboe converts that to the tablet's own rate.

## Not verified in the cloud session

Kotlin and Gradle cannot be compiled there. The C core is built and tested on a desktop (`tests/run_tests.sh`),
`native-lib.cpp` is checked against Oboe's headers, and `tests/port/jni_names.py` checks that every Kotlin call has
its JNI function. Everything else is first compiled on your machine.
