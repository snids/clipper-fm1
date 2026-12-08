# Clipper for Android

The Clipper synth (the FM-1 firmware's 23 engines and 407 sounds) as an Android app for a tablet in landscape,
played over MIDI: by MidiSeq or another app on the tablet, or a USB or Bluetooth controller. Four strips, each a
whole Clipper instrument (engine, sound, voices, effects, arpeggiator) on its own MIDI channel (strip n on channel n
at first). The sound is the firmware's own code, compiled from `../firmware` (see `../firmware/port/README.md`).

## The screen

**Top bar:** the pages, VOLUME, ALL OFF.

**Page 1, STRIPS:** the four strips and, below them, the keyboard. Each strip has its number (tap it: the strip the
SOUND and PATCHES pages show), its channel (KEYS: the keyboard below, not MIDI; CH OFF; CH 1-16) with a light that flashes when MIDI arrives on it, octave − / +; ENGINE (23) and SOUND
(that engine's sounds, ◀ ▶ to step); **SOUNDS BY KIND**: every factory sound grouped as on the FM-1 (BASS, KEYS,
PAD ...), choosing engine and sound together; **MUTE**, the arpeggiator (ARP: OFF, UP, DN ... TURNG) and its
**HOLD**; then eight faders: the four macros (BRITE TIMBR MOTN SPACE), two effects (**FX** switches between filter /
drive, chorus / delay sends, reverb send / insert mix), level and pan; a meter and the voices sounding. Centred
faders fill from the middle; double-tap a fader to reset it. The line above the faders names the fader under your
finger and its value. **KEYS:** two rows of pads, C3-B3 below and C4-B4 above, after MidiSeq's; it plays every strip
whose channel is KEYS (several: layered). A strip's own OCT moves it up or down; KEYS VELOCITY (on MASTER ·
MONITOR) sets how hard the pads play.

**Page 2, SOUND:** the chosen strip (STRIP 1-4 at the top), in three parts, with the keyboard under them: here it
plays the strip shown, whatever its channel, to hear each change as it is made:
- **VOICE:** the engine's own eight values, with its names (HYBRID's CUT RES FENV PTCH ...) and **RESET** (back to
  the sound's own values); the envelope; filter and voice (model, POLY / MONO / LEGATO / UNISON, glide, priority,
  detune, spread, vintage, mod wheel and pressure targets).
- **MOD:** LFO 1, LFO 2 and 3, envelope 2, and the modulation matrix: twelve slots, each a source, a destination and
  an amount. Sources: the LFOs, envelopes, velocity, key, mod wheel, pressure, random, slide, and MAC1-4 (the strip's
  four macro faders, so a macro can move any destination).
- **ARP:** the arpeggiator (mode, rate, octaves, gate, swing, probability, hold, order, SPICE, DICE, loop).

**Page 3, EFFECTS:** two rows of tall faders. Above: the chosen strip's insert (type, A, B, C, mix), drive and sends
(to the chorus, delay and reverb), and the master's EQ, compressor, DJ filter and DUST. Below: the master delay,
chorus and reverb the sends feed. All four strips share the master effects.

**Page 4, MASTER · MONITOR:** volume, tempo and CLOCK (MIDI: MidiSeq's clock sets the tempo; INT: the TEMPO
setting), bend range, KEYS VELOCITY (the keyboard's, kept between runs); tuning (fine tune and A4 to match other instruments, and tunings such as just intonation or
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

## Testing checklist (phase 3, third round)

The same list is in `NOTES.md` at the top of the repository. For anything that fails: what you did, what you
expected, what happened.

1. Fixes: SAMPLE and GRAIN chosen as an engine (no crash; SET / SRC menus name the sample sets); a filter MODEL
   menu names the model it plays; double-tap resets a fader (centred ones to the middle: PAN, MACRO 1-2, FILTER,
   the envelope and LFO amounts, matrix amounts, EQ LOW / MID / HIGH, DJ FILTER), everywhere; EQ bars fill from
   the middle.
2. SOUND: the keyboard under the panels plays the strip shown (STRIP 1-4), even with its channel OFF or on MIDI;
   moving a value while holding a pad changes the sound; switching strips while holding lets the note go.
3. STRIPS: the keyboard under the strips. A strip's channel menu has KEYS first; a strip on KEYS plays from the
   pads (its light flashes), two strips on KEYS play together, a strip on a MIDI channel does not hear the pads and a
   strip on KEYS does not hear MIDI. Chords (several pads at once); the pads fill the space (no header); the
   strip's OCT moves them; KEYS VELOCITY on the MASTER panel changes how hard they play, and is kept after a restart.
4. EFFECTS: two rows filling the page, tall faders with their values above; the menus (insert TYPE, delay TIME and
   MODE, reverb TYPE) in place of a fader; labels readable (COMPRESSOR, PRE-DELAY); every control works as before.
5. SOUND, MOD, matrix: the SRC menu is OFF LFO1 LFO2 LFO3 ENV1 ENV2 VEL KEY MW AT RAND SLIDE MAC1-4 (no SEQ); a
   choice sets what it names (LFO3 really modulates; MAC1 follows the strip's first macro fader).
6. At home: a MIDI keyboard; a USB audio interface chosen under AUDIO OUTPUT, unplugged and plugged back while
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
| `Keyboard.kt` | the keyboard under the strips (plays the strips on KEYS) |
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
