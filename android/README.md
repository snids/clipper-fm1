# Clipper for Android

The Clipper synth (the FM-1 firmware's 23 engines and 407 sounds) as an Android app for a tablet in landscape,
played over MIDI: by MidiSeq or another app on the tablet, or a USB or Bluetooth controller. Four strips, each a
whole Clipper instrument (engine, sound, voices, effects, arpeggiator) on its own MIDI channel (strip n on channel n
at first). The sound is the firmware's own code, compiled from `../firmware` (see `../firmware/port/README.md`).

## The screen

**Top bar:** the pages, VOLUME, REC (records what plays; red with the time while recording; tap again to stop),
ALL OFF.

**Page 1, STRIPS:** the four strips and, below them, the keyboard. Each strip has its number (tap it: the strip the
SOUND and PATCHES pages show), its channel (KEYS: the keyboard below, not MIDI; CH OFF; CH 1-16) with a light that flashes when MIDI arrives on it, octave − / +; ENGINE (23) and SOUND
(that engine's sounds, ◀ ▶ to step); **SOUNDS BY KIND**: every factory sound grouped as on the FM-1 (BASS, KEYS,
PAD ...), choosing engine and sound together; **MUTE**, the arpeggiator (ARP: OFF, UP, DN ... TURNG) and its
**HOLD**; **RST** (after the FX switcher: the faders as the sound sets them, pan and filter centred, the level and the
sound itself as they are; changing the sound keeps the faders where they are); then eight faders: the four macros (BRITE TIMBR MOTN SPACE), two effects (**FX** switches between filter /
drive, chorus / delay sends, reverb send / insert mix), level and pan; a meter and the voices sounding. BRITE and TIMBR are shaded by how much they change the
sound (the strip's colour: clearly; darker: a little; very dark: not audibly). Centred
faders fill from the middle; double-tap a fader to reset it. The line above the faders names the fader under your
finger and its value. **KEYS:** two rows of pads, C3-B3 below and C4-B4 above, after MidiSeq's; it plays the chosen
(outlined) strip alone, if its channel is KEYS (other strips on KEYS do not play; their notes held with HOLD sound
on). When the chosen strip is not on KEYS the pads are dimmed and play nothing; held pads light in the chosen
strip's colour. Choosing KEYS in a strip's channel menu also chooses that strip. A strip's own OCT moves it up or
down; KEYS VELOCITY (on MASTER · MONITOR) sets how hard the pads play.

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
channels 1-4, the master's defaults, and each strip a random engine and sound (four different engines); saved patches and setups stay. They
are files in the app's own storage, so uninstalling the app removes them.

**Page 6, SAMPLES:** the six user slots at the left, USR1-USR6 (the FM-1 has four; USR5-6 are the app's, listed after the factory sets in SET and SRC). **LOAD SAMPLE…** takes a WAV file
from the tablet (any rate, 8-32 bit or float, mono or stereo; up to 7.3 s, a longer one is shortened) for SAMPLE's
SET and GRAIN's SRC; its root note comes from its name ("pad_C3.wav") or C4, and **ROOT − / +** and **LOOP** change
it. **LOAD WAVETABLE…** takes a wavetable WAV (Serum's, or single cycles of 256 to 2048 points) for WAVE's TABL.
**PLAY ON STRIP n** puts the chosen strip on that slot; **CLEAR** empties it. The slots are kept between runs and
are not part of setups or INITIALIZE. **RECORDINGS** at the right: REC / STOP, and each recording (24-bit stereo
WAV, named by date) with **PLAY**, **SHARE** (to another app: Drive, mail, a DAW), **SAVE TO…** (a copy into a folder
of the tablet, Downloads ...), **RENAME**, **DELETE**. Leaving the app stops a recording and keeps it.

The setup is saved when the app goes to the background and comes back at the next start.

**Voices:** 8 per strip, all four strips at once (32). Your tablet measured 13 % load (15 % peak) with 16; the
heaviest engines (HYBRID, JUNO) cost about twice the average.

## First time: get the project into Android Studio

1. Android Studio's Welcome screen: **Clone Repository**. URL: `https://github.com/snids/clipper-fm1`. Clone.
2. When it opens the top folder: check the branch widget (bottom right or top left) says `main` (if not:
   **Remote Branches** → `origin/main` → **Checkout**).
3. **File → Close Project**. On the Welcome screen: **Open**, and choose the `android` folder inside the clone (not
   the top folder: it has no Gradle files, so Studio says "unable to find Gradle tasks to build"). **Trust** it.
4. Let Gradle sync. Accept what it offers to install (the Android 37 platform, the NDK, CMake 3.22.1).
5. Connect the tablet over USB with USB debugging on, choose it in the device menu, press **▶ Run**.

The first build takes a few minutes: it compiles the firmware's C code for the tablet.

**Later updates:** **Git → Pull** (`main`), then **▶ Run**.

**If the build fails:** copy the red text from the **Build** panel (the first error is the one that matters) and
paste it into the chat.

## Testing checklist (phase 4, first round)

The same list is in `NOTES.md` at the top of the repository. For anything that fails: what you did, what you
expected, what happened.

1. SAMPLES page (the sixth tab): LOAD SAMPLE… on USR1 with a WAV from the tablet; the slot shows its name, length,
   root and LOOP. PLAY ON STRIP 1 sets strip 1 to SAMPLE on that slot: the pads play it, pitched from its root
   (a file named with its note, "pad_C3.wav", gets that root). ROOT − / + and LOOP change it as it plays. A sample
   longer than 7.3 s is shortened (the message says so).
2. GRAIN: choose it on a strip, SRC USR1: it plays the same sample.
3. LOAD WAVETABLE… on USR2 with a wavetable WAV (Serum's, or single cycles of 256-2048 points); WAVE, TABL USR2
   plays it, MORPH sweeps its frames. A plain WAV refused as a wavetable says why.
4. CLEAR empties a slot (a strip playing it goes quiet, no crash). Close the app and start it again: the slots are
   as they were.
5. REC in the top bar: it turns red and counts the seconds; play; STOP. The recording appears under RECORDINGS with
   its length; PLAY plays it (again: stops), SHARE sends it to another app (Drive, mail), SAVE TO… writes a copy to a
   folder you choose (Downloads), RENAME, DELETE (asks first). Leaving the app while recording stops and keeps it.
6. At home: a MIDI keyboard; a USB audio interface chosen under AUDIO OUTPUT, unplugged and plugged back while
   playing (also while recording).
7. PATCHES, INITIALIZE: each strip gets a random engine and sound (four different engines; the message names
   them); channels 1-4 and the master as at the start. Again: a new draw.
8. SAMPLES: six slots, USR1-6; the help text at the top shows whole. A sample in USR5 plays on SAMPLE (SET USR5,
   at the end of the SET menu, after the factory sets) and GRAIN; a wavetable in USR6 on WAVE (TABL USR6).
9. Macros: TIMBR now does something on every engine, and something other than BRITE: DIGITAL (feedback: grit; BRITE
   the brightness), ANALOG (drive), TRIO (detune), LOFI (duty, crush), SAMPLE (drive), WHEEL (overdrive; BRITE tilts
   the drawbars), PHYS (structure), ACID (distortion), STRINGS (shape), MACRO (TIMB), WSEQ (crossfade), HYBRID (M2,
   the oscillators' shapes), FM6 (feedback). TERRAIN with TIMBR down is no longer silent. The other engines as before
   (WAVE: the table's position, GRAIN: the position, JUNO: PW ...).
10. STRIPS: the BRITE and TIMBR faders are shaded by how much they change the strip's sound: the strip's colour
   (clearly), darker (a little), very dark (not audibly). Changing the sound changes the shade (e.g. most DIGITAL
   sounds: both bright; some FMX sounds: BRITE very dark).
11. STRIPS: changing the engine, the sound (◀ ▶) or a sound from SOUNDS BY KIND keeps the eight faders where they
   are (macros, drive, sends, insert mix, level, pan, filter). **RST** (right of the FX switcher) puts the faders back as
   the sound sets them (macros, drive, sends, insert mix), pan and filter to the middle; the level, the sound, its
   values edited on SOUND and the arpeggiator stay.
12. A strip on SAMPLE, GRAIN or WAVE whose SET / SRC / TABL (SOUND page) is a user slot shows it on its SOUND
   button: "USR1 · SAW ENSEMBLE" (the slot plays with that factory sound's other values).
13. The keyboard under the strips plays only the chosen (outlined) strip, if its channel is KEYS: put strips 1 and 2
   on KEYS, choose 1 and play (2 is silent), choose 2 (1 is silent). Choose a strip not on KEYS: the pads dim and
   play nothing. Held pads light in the chosen strip's colour. Hold a pad, choose another strip, let go: no note
   sticks. Turn HOLD on for strip 1, play a chord on it, choose strip 2 and play: strip 1's chord sounds on until
   HOLD is turned off. Choosing KEYS in a strip's channel menu also chooses that strip. On SOUND the keyboard plays
   the strip shown, as before.
14. SOUND, MOD, matrix DST menu: OFF PITCH CUTOFF SHAPE AMP PAN LFO2 RATE, then the engine's values the matrix can
   move (no TABL, ALG, WAVE, SET, MODEL ...; no second CUT; a value named like a common one as "E·PITCH"). Slots
   7-12 show the engine's names as 1-6 do (they showed E1-E8). A slot set to one no longer offered shows it with
   "(none)".
15. Names: the strip's FILTER fader and the one on SOUND (FILTER · VOICE) read DJ FILTER (the strip's low-pass /
   high-pass after the sound, as the master's); SOUND's MODEL reads FILTER MODEL (the sound's own filter).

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
| `Keyboard.kt` | the keyboard under the strips (plays the chosen strip, if on KEYS) |
| `StripCard.kt`, `SoundPage.kt`, `EffectsPage.kt`, `MasterPage.kt`, `PatchPage.kt` | page 1's strips, pages 2 to 5 |
| `Controls.kt` | a control for any parameter, built from the core's list (fader or menu, readout) |
| `Params.kt` | what the screen reads: the sound catalogue, a strip's and the master's state, full names |
| `Outputs.kt` | the audio outputs, and the one chosen |
| `Patches.kt` | the saved patches and setups, as files |
| `SamplesPage.kt` | page 6: the user slots and the recordings |
| `Slots.kt` | the user slots USR1-6: importing a WAV, keeping the slots as files |
| `Recordings.kt` | recording to WAV, and playing, sharing, saving, renaming, deleting recordings |
| `Widgets.kt`, `Fader.kt` | buttons, menus and faders (from Tonitor) |

The engines run at 44.1 kHz, the FM-1's rate; Oboe converts that to the tablet's own rate.

## Not verified in the cloud session

Kotlin and Gradle cannot be compiled there. The C core is built and tested on a desktop (`tests/run_tests.sh`),
`native-lib.cpp` is checked against Oboe's headers, and `tests/port/jni_names.py` checks that every Kotlin call has
its JNI function. Everything else is first compiled on your machine.
