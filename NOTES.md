# Clipper for Android: notes

Open work for the Android port (see `ANDROID_PORT_BLUEPRINT.md` for the method, `CLAUDE.md` for where things are).
Move fixed items to **Done**.

## Status

Phase 3 (the real interface): done, all rounds passed on the tablet. Phase 4, first round in place (not compiled
yet): user samples and wavetables in USR1-6 (the SAMPLES page), WAV recording of what plays (REC in the top bar).
Still to do in Phase 4: the at-home tests (a MIDI keyboard; a USB audio interface), refinements from playing.

## Bugs

- Upstream (not the port's): `tests/run_tests.sh`'s editor fuzz under ASan does not link since 1.3.1
  (`project.c` `persist_boot` uses `FL_JEDEC_OK`, which the fuzz harness never gets from
  `firmware/hal/fm1_flash_id.h`). Every other host test passes, before and after the port's hooks.

- Upstream (FM-1 panel): the matrix's slots 7-12 show their destinations as E1-E8, not the engine's names
  (params.c `track_desc` names slots 1-6 only). The port works round it.

## Not verified in the cloud session

- Phase 2 checklist items 6 (USB / Bluetooth MIDI keyboard: channel, program change, bend, mod wheel, sustain) and
  12 (headphones / USB audio interface plugged in while playing): not tried on the tablet yet.
- The phase 3 Kotlin (pages, controls, outputs, patches) has not been compiled anywhere yet.
- The Android app (`android/`): Kotlin and Gradle never compiled here. `native-lib.cpp` is syntax-checked against
  Oboe 1.9.0's headers with a desktop compiler, and `tests/port/jni_names.py` checks the Kotlin calls against the JNI
  functions; the build files are Tonitor's (which built in December 2026), renamed.
- The FM-1 build itself (no JieLi toolchain here): the hooks' defaults keep its sources as they were, and the host
  tests (golden audio hashes included) pass, but `tests/target_budget.py` (the render loops' instruction counts in
  `build/felucca.dis`) was not run. `wave_osc` now takes its table as a parameter: rerun it after `./build.sh`.

## Ideas

Possible additions (none planned yet; the firmware has the code for each):

- **MOD SEQ lanes editor**: a page to draw the modulation sequencer's lanes; it would bring back its settings (rate,
  length, smoothing, start), dropped from SOUND for want of the lanes.
- **DX7 `.syx` banks into FM6 / FMX**: load a 32-voice bank file from the tablet and play its voices.
- **Scala `.scl` tunings into the USER tuning**: any tuning file for the master's TUNING (A4 and fine tune stay).
- **Sends as matrix destinations**: DELAY SEND and REVERB SEND (dub throws from the mod wheel or pressure, swells
  from an envelope, rhythmic echoes from an LFO), perhaps INSERT MIX; not the chorus send (hardly heard moving). The
  sends are per strip, the matrix per voice: the strip-wide sources (free LFOs, MW, AT, MAC1-4) fit; per-note ones
  (ENV, VEL, KEY, RAND) would follow the newest note, as PAN does. Port-only destinations after MT_E1+7 (a hook),
  evaluated per strip in fx.c, gliding as the sends do (no clicks). About half a day with a test.
- **Macros on the SOUND page too** (removed in phase 3 at the user's request: they are on the strip cards), for a
  single view of a sound.
- **Faders that move with their modulation**, as in the Mutables app: a fader or knob whose parameter is a matrix
  destination shows the modulated value live (an indicator riding along the control), not only the set value.
- The firmware's RANDOM (by section) and MORPH on a strip.
- Two-thread rendering through the firmware's second-core split (`cpu1_run`), if the tablet's load needs it.
- Render natively at 48 kHz (tables are generated for 44.1 kHz).

## Testing checklist

Phase 4, first round (also in `android/README.md`). For anything that fails: what you did, what you expected,
what happened.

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

## Done

- Phase 0: blueprint saved, `CLAUDE.md` and `NOTES.md` created, firmware assessed.
- Phase 1: the core (`firmware/port/clipper_core.[ch]`, `gen/`, `tools/port_gen.sh`); hooks `NPART`,
  `PORT_STRIPS`, `VOICE_BUDGET`, `WT_CACHES`, `RING_PUBLISH` / `RING_ACQUIRE` (FM-1 defaults unchanged);
  `clipper_cli` (`check`, `threads`, `midi`) in `tests/run_tests.sh` with ASan + UBSan and the `gen/` check.
  Found and fixed on the way: strip 2's arp never ran (its MIDI took the MULTI layer's path, straight to the voices: hooked), FM6
  patches need the main loop's `fm6_poll` (now in `cl_tick`), WAVE's single table cache.
- Phase 2: the Android project (`android/`, from Tonitor's: AGP 9.5.1, Gradle 9.6.0, Oboe 1.9.0, views in code):
  Oboe stream at 44.1 kHz with resampling and a performance hint, JNI for the whole core interface, the control
  thread with a 10 ms core tick, the state file, "Clipper Synth" MIDI device service, USB / Bluetooth controllers,
  a MIDI parser that passes clock and START / STOP on, the test screen; `tests/port/jni_names.py` in
  `tests/run_tests.sh`. Built first time on the user's machine; the test screen's checklist passed on the tablet
  (6 and 12 not tried yet).
- Phase 3: the four pages (`StripCard`, `SoundPage` with the 12-slot matrix, `MasterPage` with the monitor and the
  output picker, `PatchPage` / `Patches` after Tonitor's), controls built from the core's parameter list
  (`Controls.kt`: fader or menu by what the core publishes, readout with full names), `Outputs.kt` and
  `setOutput` / `deviceId` in `native-lib.cpp` (the chosen output, else Android's), a second read of a strip after
  each change (a MIDI CC lands in the render a block later); `VOICE_BUDGET` 32 after the tablet's 13 % load (15 %
  peak) with 16.
- Phase 3, second round (the user's notes after the first round passed): ocean colours (night sea, sky, sun,
  sunset) and an icon of four interlocking rings; SOUND is VOICE (a wider ENGINE panel with RESET: `cl_engine_reset`),
  MOD, ARP (macros, insert and the mod sequencer's settings off it); a new EFFECTS page (the strip's insert, drive
  and sends, the master delay, chorus, reverb, EQ and dynamics); MASTER · MONITOR is the master, tuning (kept: it
  applies to every note played) and the monitor; INITIALIZE on PATCHES (`cl_reset`: the state as at the start,
  checked byte for byte in `clipper_cli check`; the tuning and bend range are restored too).
- Phase 3, second round: passed on the tablet. Third round (keyboard, fixes): passed.
- Phase 3, third round: EFFECTS as two rows of tall faders (`ParamPanel(vertical = true)`, `ParamControl` `tall`:
  value above, a menu for named values); the matrix's SRC menu without SEQ1-4 (shown still if a slot holds one) and
  LFO3 after LFO2; the keyboard on STRIPS (`Keyboard.kt`: pads only, C3-B4, the velocity `KeyVelocity` on MASTER; the core's channel `CL_KEYS` and `cl_keys`, routed as
  MIDI is through `to_strips`, its activity at `cl_midi_activity(16)`; checked in `clipper_cli check`). Tuning kept (the user asked its use: matching other instruments, historical and maqam scales).
- Fixed after the user's report: choosing SAMPLE or GRAIN crashed the app. The core's value text read a named list
  from 0, not from its minimum: SAMPLE's SET and GRAIN's SRC run 4..7, so the app (it reads every named value for
  its menus) read past the list; FMODEL's names were one off as well. `clipper_cli check` now reads every named
  value of every engine (under ASan in the run). The EQ (dB around the middle) is now centred (`bipolar`);
  double-tap reset is the fader's own test (a tap that moved a little still counts).
- The keyboard on SOUND too: it plays the strip shown, whatever its channel (`cl_play`; checked).
- Voices: 32 (8 per strip) confirmed on the tablet: under 20 % load with four strips holding big chords (16 voices
  had measured 13 %, peak 15 %). Desktop costs per engine for reference (16 voices, four strips of one engine):
  HYBRID 2.5 %, JUNO 2.1 %, FMX 1.6 %, PHYS / VOICE / STRINGS 1.4 %, the rest under 1.3 %.
- Phase 4, first round: the user slots (`clipper_slots.c`: a WAV reader for any rate and bit depth, to IMA ADPCM at
  22.05 kHz for SAMPLE / GRAIN, or to 16-frame tables for WAVE; slot files kept as the FM-1 keeps them in flash;
  checked in `clipper_cli check` and imported during the threads test), the `SMP_SEL_MIN` and `SMP_BYTE` hooks
  (USR1-4 in SAMPLE's SET and GRAIN's SRC; slots read by address, which fixes the 64-bit offset bug), the SAMPLES
  page (`Slots.kt`, `Recordings.kt`, `SamplesPage.kt`), WAV recording (24-bit stereo, a lock-free ring from the
  audio callback to a writer thread; REC on the top bar). Found on the way: `cl_defaults` during an engine fade
  rendered the new engine with the old one's values (ASan): it now ends the fade; the threads test runs under ASan.
- Phase 4: six user slots (`SMP_NSLOTS` hook: USR5-6 after the sets, so stored SET values keep their meaning;
  `cl_slot_value`; checked); the SAMPLES page's help text no longer cut off; INITIALIZE draws a random engine and
  sound per strip.
- TIMBR on every engine (the user's report: it often did little, and on DIGITAL the same as BRITE): the
  `PORT_TIMBRE` hook (`vmod_t.timbre`, the macro alone; the shape and its modulation as on the FM-1), a target of
  its own per engine (see `firmware/port/README.md`), BRITE on WHEEL; checked in `clipper_cli check` (measured: 12
  engines had TIMBR doing nothing, DIGITAL the same as BRITE, TERRAIN silent at TIMBR -64).
- The strips' BRITE and TIMBR faders shaded by their effect on the sound (the user's idea): `clipper_cli impact`
  renders every factory sound with each macro down, at 0 and up (each from the same state: a fork, so the renders
  are exact), compares third-octave spectra and writes `firmware/port/macro_impact.h` (0 under 1 dB rms, 1 under
  3 dB, 2 above); `cl_macro_impact`; `tests/run_tests.sh` checks the header is current. Measured: BRITE 42 sounds
  none, 20 a little; TIMBR 41 none, 70 a little (of 407). The shade follows the factory sound, not later edits of
  its values. Ideas: FMX's BRITE (16 sounds: nothing), HYBRID and FM6's TIMBR.
- A sound change keeps the strip card's faders (the user's choice; the FM-1 loads the sound's macros, drive and
  sends): `cl_set_sound` keeps MAC1-4, DIST, the sends and INS_MIX (level, pan, filter, mute and a player's arp the
  firmware keeps already); RST on the strip card, `cl_strip_reset`: those faders as the sound loads them (worked
  out without loading it: the sound, SOUND's edits and the arp stay), pan and filter centred, level kept. INITIALIZE resets each random sound. Checked in `clipper_cli check`.
- The matrix's destinations (the user's review): slots 7-12 named E1-E8 instead of the engine's values (params.c
  `track_desc` names 1-6 only: the port's `strip_desc` maps them); the engine's lists (TABL, ALG, WAVE, SET, MODEL,
  ratios ...) and unnamed values were offered but the matrix ignores them (voice.c: `F_ENUM` skipped), named
  selectors (FM6 ALG / PTCH, FMX PTCH) jumped: `cl_mod_dest_ok`, the menu offers only what acts; the engine's CUT is
  the same as the common CUT (both add to the cutoff): hidden, the common one shown as CUTOFF, LFO2 as LFO2 RATE.
  MAC1-4 stay sources (the macro faders as modulation sources). Checked in `clipper_cli check`.
- Passed on the tablet: RST (faders only), the strip's SOUND button naming a user slot ("USR1 · SAW ENSEMBLE":
  SET / SRC / TABL is one value of the factory sound the strip plays).
- The STRIPS keyboard plays only the chosen strip, if it is on KEYS (as in Tonitor): `cl_keys(strip, note,
  velocity)`, a note-on to that strip alone (`to_strips`' strip filter), a note-off to every strip on KEYS (a pad
  let go after another strip is chosen does not stick); other strips' held notes (HOLD with the arp off: the
  firmware's keyboard hold) sound on. The pads dim (0.4) when the chosen strip is not on KEYS and light in its
  colour; KEYS chosen in a strip's channel menu chooses that strip. Checked in `clipper_cli check`. Passed on the tablet
  (checklist 13).
