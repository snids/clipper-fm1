# Clipper for Android: notes

Open work for the Android port (see `ANDROID_PORT_BLUEPRINT.md` for the method, `CLAUDE.md` for where things are).
Move fixed items to **Done**.

## Status

Phase 3 (the real interface): done, all rounds passed on the tablet (the keyboard, the SAMPLE / GRAIN fix,
double-tap, EFFECTS layout included). Next: Phase 4: user samples and wavetables (fix the 64-bit slot offset in
`eng_sample.c` first, see Bugs), WAV recording of the master, the at-home tests (a MIDI keyboard; a USB audio
interface), refinements from playing.

## Phase 0: assessment of Clipper 1.3.1

**Lineage and shape.** Felucca → SLOOP → Clipper. One compilation unit (`firmware/src/felucca.c`), header-only HAL,
everything `static`, fixed-point Q15 DSP, 44.1 kHz, blocks of `CTL` = 32 frames, I2S halves of 256. Built as a
synth (`CLIPPER_SYNTH 1`, the FM-1 default) or as SLOOP's groovebox (`CLIPPER_SYNTH 0`, used by part of the tests).
23 engines, 407 factory sounds: sounds are **fixed presets** (engine × preset index), not seeds.

**Host harness.** There is no `tests/host/host.c`: the harness is `tests/hostsim.c` plus about 70 test programs run by
`tests/run_tests.sh` (`HOST_ONLY=1` skips the parts that need the JieLi toolchain). It already links `-lm`. Generated
headers go to `build/gen/` from `tools/gen_*.py` (Python 3; Pillow for the font, icons and logo). The second core
has a host double (`tests/cpu1_host.c`, inline or as a thread).

**Layers.**

| Layer | Files | In the port |
| --- | --- | --- |
| HAL, boot, loader | `firmware/hal/`, `crt0.S`, `app.ld`, `loader/`, `main.c` | dropped |
| USB, TRS MIDI, update, recovery, console, editor SysEx | `usb.c`, `midi_uart.c`, `ota.c`, `recovery.c`, `console.c`, `editor*.c` | dropped (the MIDI in queue `midi_in_q` lives in `usb.c`: the port supplies its own) |
| Screen | `lcd.c`, `gfx.c`, `icons.c`, `ui_draw.c`, `ui_vis.c`, `splash.c` | dropped / stubbed |
| DSP | `dsp.c`, `engines.c`, `eng_*.c`, `fm6_core.c`, `phys_*.c`, `fx.c` (inserts, chorus, delay, 4 reverbs, DJ filter, limiter), `bus.c` (master EQ, compressor) | **kept unchanged** |
| Voices, modulation | `voice.c` (voice pool, shared budget, matrix, LFO 2/3, ENV 2, MOD SEQ, MPE, tunings) | **kept**, configured by hooks |
| Parameters | `params.c` (`TP[]` per part, `GP[]` global: label, format, range, default, value names) | **kept**: gives `tn_param_info` almost for free |
| Sequencer, arp, MIDI in | `seq.c` (events per block, MIDI in parsing, CC map, arp, sequencer), `arranger.c` | **kept** (MIDI is consumed here, on the audio thread); sequencer and arp left idle |
| Panel UI | `ui.c`, `ui_synth.c`, `ui_input.c`, `ui_layers.c`, `ui_menu.c`, `ui_song.c`, `ui_studio.c`, `panel.c` | not compiled if possible; the few helpers needed (`apply_preset_to`, `set_engine_of`) re-implemented, as `hostsim.c` does |
| Persistence | `storage.c`, `project.c`, `upreset.c` | flash dropped; the app saves its own state |

**Seams.**

- Render: `mix_block(int32_t *out, n ≤ CTL)` (`fx.c`): events → each part → sends → buses → master EQ/comp →
  MASTER → limiter → knee; interleaved stereo Q15. `audio.c` only shifts to 24 bit. `wt_service()` (WAVE's
  band-limited tables) must run on the main-loop side between blocks.
- MIDI: 4-byte USB-MIDI packets into `midi_in_q` (ring, `mi_w` / `mi_r`), consumed in `events_block()` on the audio
  side: notes start inside the render, the control side never has to wait for them. Routing: `midi_track(ch)`.
- Notes: `trk_note_on(t, note, vel)` / `trk_note_off(t, note)` (`voice.c`).
- Settings: `trk[i].p[P_COUNT]` (about 160 values per part: level, pan, ADSR, filter env, LFO 1/2/3, ENV 2, the
  12-slot matrix, INSERT, MOD SEQ, four macros, voice mode, glide, spread, vintage, sends, DIST, the part filter, and
  the engine's own eight `P_E0..P_E7` with per-engine names) and `song.g[G_COUNT]` (delay, reverb type / size /
  damping / pre-delay, chorus, master EQ and COMP, DJ filter, DUST, tune, BPM).
- Sound records: engine + preset + `p[]` + the engine-side patches (HYBRID `hy_cur`, FMX `fmx_cur`, FM6 `fm6_patch`)
  + the MOD SEQ steps (`t->ms`).
- CCs: `MIDI_CC_MAP` (`seq.c`: 5 glide, 7 level, 10 pan, 71 resonance, 72/73/75 R/A/D, 74 cutoff, 76–78 LFO,
  91/93/94 sends) plus 1 mod wheel, 11 expression, 64 sustain, 16–19 macros, 20 MORPH, pitch bend, pressure.
- Sizes: `NPART` 3 synth parts, `NTRK` 4 (+ the drum track), `NVOICE` 8 (both the per-part pool and the shared
  budget), `FS` 44100 (`#ifndef`, tables generated for it).

**What breaks with true concurrency or with more parts (each needs a hook, default = FM-1 behaviour).**

1. `midi_in_q` reader (`seq.c` `events_block`): index then slot with no acquire fence → `RING_ACQUIRE()`.
2. `midi_in_q` producers: USB and UART ISRs on the FM-1; MIDI threads in the port → producer lock.
3. Patch hand-offs (HYBRID `hy_gen`, FM6 `fm6_pgen`, FMX `fmx_dirty`) rely on `RING_PUBLISH()` → a real fence.
4. **WAVE's wavetable cache** (`wt_mip`, 64 KB) holds one table, for "the instrument" (tracks 1–2 only:
   `wt_wanted`). Several strips on WAVE with different tables would fight over it → a cache per strip in the port.
5. **Single-instrument assumptions of the synth build:** `trk_silent` (only tracks 1–2 sound), `midi_track` (every
   channel to track 1), `ctl_part` (every part follows part 1's bend / mod wheel / pedal unless MULTI), the LAYER
   routing in `trk_note_on` and its settings aliased in track 2's pattern parameters (`P_LYMODE` …), `seq.c` loops
   limited to track 1, the undo history on track 1.
6. Per-track bit masks are `uint8_t` (`panic_req`, `arp_keep_req`, `song.rec`, `song.solo`): at most 8 tracks
   including the drum track (7 strips) unless widened. With 4 strips (the plan) they fit: no change.
7. `NVOICE` is both the per-part pool and the shared budget ("cannot happen with 3 parts"): 4 strips need a
   separate total budget (hook).
8. Voice shedding is in the FM-1's audio ISR (`audio.c`), not in `mix_block`: the port does its own, on sustained
   load (`shed_voice()`).
9. Second core: `voice.c` can hand half the voices to CPU1 (`cpu1_run` / `cpu1_wait`). Off in the port at first; the
   host double's thread mode could later give real two-thread rendering on the tablet.
10. Flash-only data: user sample slots / user wavetables (XIP pointers): stubbed empty. SAMPLE and GRAIN use
    Clipper's own synthesized sets (generated header), so they still work.

## Port plan (approved)

**Strips.** 4 strips (the user's choice: Clipper is a playing synth, not a drone synth), each a full Clipper part:
engine, preset, its own voices, effects chain, sends. `NPART` 4 via a hook (`NTRK` 5 with the unused drum track: the
`uint8_t` track masks still fit), a total voice budget separate from the per-part pool (start: 8 per strip, 16 in
total; set from the tablet's load figures). The LAYER / SPLIT / MULTI feature is dropped (strips replace it). Four
cards side by side, each with room for more than Tonitor's eight faders.

**MIDI.** Per-strip channel (default strip n = channel n, 0 = off), octave transpose, velocity; pitch bend, mod
wheel, pressure, sustain, expression per strip (`ctl_part` per part); the CC map on each strip's channel; MPE off.
MIDI clock from MidiSeq sets the tempo (delay times, synced LFOs); a BPM setting otherwise.

**Kept:** all 23 engines and 407 presets, the matrix, LFOs, ENV 2, macros, INSERT, voice modes (POLY / MONO /
LEGATO / UNISON / UNI2 / UNI4), glide, spread, vintage, tunings, the master effects (chorus, delay MONO / PING /
TAPE, ROOM / PLATE / HALL / SHIMMER reverbs, EQ, COMP, DJ filter, DUST, limiter).

**Arpeggiator (kept, the user's choice):** one per strip, the firmware's own (`seq.c` `arp_tick`: 15 modes with
TURNG, RATE, OCT, GATE, swing, probability, HOLD, ORDER, SPICE / DICE / LOOP). The synth build runs it for track 1
only (`seq.c`: `CLIPPER_SYNTH ? 1u : NPART`): a hook runs it for every strip. It follows MidiSeq's MIDI clock and
START / STOP (`mclk_*`, already in `seq.c`), else free at the app's BPM. Controls on the SOUND page and an ARP
on / off and HOLD on each strip card. The preset's own arp settings load with the sound, as on the FM-1.

**User samples and wavetables (kept, at the user's request):** the four user slots, as on the FM-1 (SAMPLE and
GRAIN's USR1..4, WAVE's USR1..4). The app imports WAV files from the tablet (file picker), converts them to the
firmware's slot format (the editor's / `tools/fm1_sample_upload.py`'s conversion, ported) and hands the core a RAM
image (`SMP_USER_XIP` is already a hook: the host tests use it). Slots are saved with the setup. Phase 3 or 4.

**USB audio (out to a USB audio interface on the tablet):** the FM-1's USB audio makes it a sound card for a computer. An Android app cannot
make the tablet a USB audio device. What the app offers instead: playing out through a USB audio interface plugged
into the tablet (Oboe uses it as the output; an output picker on the MONITOR page, the user's choice), and recording the master output
to a WAV file in app storage.

**Dropped:** step sequencer, chords / scales on the keys, song / arranger,
drum machine, SLICE, the web editor protocol, UNDO / COMPARE (the app has patches instead).

**UI (blueprint section 8).**

1. **STRIPS:** per card: number, channel, octave − / +, engine menu (23) and a sound menu listing only that
   engine's presets (about 18 on average), ◀ ▶ preset step, MUTE; a SOUNDS browser across all 407 by the firmware's
   own kinds (BASS KEYS ORGN PAD LEAD PLCK STAB FX, `ui.c` `BANK[]`) that sets engine and sound together; eight
   faders: the four macros (BRITE TIMBR MOTN SPACE), two FX faders with an FX button cycling filter / drive →
   chorus / delay → reverb / insert mix, level, pan; meter.
2. **SOUND:** strip selector; ADSR and filter envelope; the engine's own eight values (its names); voice mode,
   glide, spread, vintage; LFO 1/2/3, ENV 2; the 12-slot matrix as a source × destination grid; INSERT.
3. **MASTER · MONITOR:** delay, reverb, chorus, EQ, COMP, DJ filter, DUST, tune, BPM / clock; load and peak, MIDI
   lights, last message, CC guide.
4. **PATCHES:** strip patches and whole setups, as in Tonitor.

**Phases** as in the blueprint: 1 core library and desktop tool (all tested here), 2 sound on the tablet, 3 the real
interface, 4 refinement from testing.

## Bugs

- Upstream (not the port's): `tests/run_tests.sh`'s editor fuzz under ASan does not link since 1.3.1
  (`project.c` `persist_boot` uses `FL_JEDEC_OK`, which the fuzz harness never gets from
  `firmware/hal/fm1_flash_id.h`). Every other host test passes, before and after the port's hooks.
- For Phase 3 (user samples): `eng_sample.c` rebases a slot's zones as a 32-bit offset from `SMP_DATA`
  (`(uint32_t)(uintptr_t)` of two pointers). On a 64-bit tablet the RAM slots may lie below `SMP_DATA` or more
  than 4 GB away: give the slots a place the offsets work from (or a hook for the base) before filling them.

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

- The macros on the SOUND page too (removed in phase 3 at the user's request: they are on the strip cards), if a
  single view of a sound is wanted.
- The modulation sequencer: its settings (rate, length, smoothing, start) were on SOUND and are dropped (the user's
  choice: no use without its lanes). The settings stay as a sound or a patch sets them; an editor for the lanes would
  bring them back.

- Two-thread rendering through the firmware's second-core split (`cpu1_run`), if the tablet's load needs it.
- Render natively at 48 kHz (tables are generated for 44.1 kHz).
- DX7 `.syx` banks into FM6 / FMX, Scala `.scl` tunings, user wavetables: the firmware has the code.
- The MOD SEQ's lanes as an editor page; the firmware's RANDOM (by section) and MORPH on a strip.

## Testing checklist

Phase 3, third round (also in `android/README.md`). For anything that fails: what you did, what you expected,
what happened.

1. STRIPS: the keyboard under the strips. A strip's channel menu has KEYS first; a strip on KEYS plays from the
   pads (its light flashes), two strips on KEYS play together, a strip on a MIDI channel does not hear the pads and a
   strip on KEYS does not hear MIDI. Chords; the pads fill the space (no header); the strip's OCT moves them; KEYS
   VELOCITY on the MASTER panel changes how hard they play, and is kept after a restart.
2. EFFECTS: two rows filling the page, tall faders with their values above; the menus (insert TYPE, delay TIME and
   MODE, reverb TYPE) in place of a fader; labels readable (COMPRESSOR, PRE-DELAY); every control works as before.
3. SOUND, MOD, matrix: the SRC menu is OFF LFO1 LFO2 LFO3 ENV1 ENV2 VEL KEY MW AT RAND SLIDE MAC1-4 (no SEQ); a
   choice sets what it names (LFO3 really modulates; MAC1 follows the strip's first macro fader).
4. At home: a MIDI keyboard; a USB audio interface chosen, unplugged and plugged back while playing.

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
