# Clipper's core for Android

The synth core of the Android app (`android/`, from Phase 2): Clipper's own sound code, compiled from
`firmware/src` (not a copy), behind a small C interface. See `ANDROID_PORT_BLUEPRINT.md` for the method and
`NOTES.md` for open work.

| File | What |
| --- | --- |
| `clipper_core.h` | the interface the app calls (the only header it needs) |
| `clipper_core.c` | one compilation unit: the port's configuration, stand-ins for the FM-1's hardware, the firmware's sources, the interface |
| `gen/` | the generated tables the firmware includes (`tools/port_gen.sh`; committed: Android Studio runs no Python) |

## What it is

- **Four strips**, each one of the firmware's synth parts: its own engine (23), factory sound (407), voices
  (8 each, up to 32 at once), effects chain, sends, modulation and **arpeggiator**. The master effects (chorus,
  delay, reverbs, EQ, compressor, DJ filter, DUST, limiter) are shared, as on the FM-1.
- **MIDI**: each strip listens on its own channel (several strips may share one, a channel 0 strip hears
  nothing), with an octave shift. Pitch bend, mod wheel, pressure, sustain, expression and the firmware's CC map
  act on the strip; a program change picks a sound from the firmware's list by kind (bank: CC 0). MIDI clock and
  START / STOP set the tempo when CLOCK is MIDI.
- **The screen's keyboard**: a strip on channel `CL_KEYS` (17) hears `cl_keys(note, velocity)` instead of MIDI,
  routed the same way (octave shift, notes held); several strips may be on it.
- **Parameters** are published as a list of stable keys (`cl_param_key`: `LEVEL`, `MAC1`, `ARP_MODE`, `E0`…),
  with the firmware's own labels, ranges and value texts (the engine's names for `E0`…`E7`).
- **State**: a versioned blob of the whole setup and one of a strip's sound (`cl_state_*`, `cl_strip_patch_*`).
  The engine-side patches (HYBRID, FMX, FM6) follow from their PTCH value, as on the FM-1.

## Threads

| The FM-1 | The port |
| --- | --- |
| main loop | control calls, serialised by `ctl_lock`; the app makes them from one control thread |
| audio ISR (`mix_block`) | `cl_render` on the audio thread; it holds `audio_lock` for its call and never takes `ctl_lock` |
| interrupts off (`fm1_irq_off`) | `audio_lock` taken by the control side: a sound load, a value set, WAVE's table build (microseconds each) |
| USB / TRS MIDI ISRs | `cl_midi` on any thread, under `midi_lock`, into the firmware's MIDI queue; the render reads it |

Lock order: `ctl_lock` → `audio_lock` → `midi_lock`, `ctl_lock` → `midi_lock`. The control side never waits for the render (no
call blocks on audio progress), so a lost stream cannot hang it; `clipper_cli threads` checks this.

## Hooks in the firmware

The firmware is changed only through `#ifndef` hooks whose default is the FM-1's behaviour (`core.h`):

| Hook | FM-1 | Port |
| --- | --- | --- |
| `NPART` | 3 | 4 (strips; `NTRK` = `NPART` + 1, the drum track unused) |
| `PORT_STRIPS` | 0 | 1: every part sounds (MUTE only), channel k plays part k (`seq.c midi_track`), each part its own controllers (`ctl_part`), no layer, every part's arpeggiator runs |
| `VOICE_BUDGET` | `NVOICE` | 32 (voices at once, all strips: every strip its 8; the tablet measured 13 % load with 16) |
| `WT_CACHES` | 1 | 4: WAVE's band-limited tables, one per strip (`eng_wave.c`) |
| `RING_PUBLISH` / `RING_ACQUIRE` | compiler barrier / nothing | real fences (the MIDI queue, patch and fade hand-offs, WAVE's tables) |
| `SMP_SEL_MIN` | `SMP_SET_MIN` | 0: SAMPLE's SET and GRAIN's SRC offer the user slots USR1-4 (values 0-3) |
| `SMP_NSLOTS` (`SMP_XNAMES`, `WT_XNAMES`) | `SMP_USER_SLOTS` (4) | 6: USR5-6 after the factory sets in SET / SRC (stored values keep their meaning), after USR4 in TABL (`cl_slot_value` gives the value) |
| `PORT_TIMBRE` | 0 | 1: the TIMBR macro reaches every engine (`vmod_t.timbre`): DIGITAL FB (BRITE keeps the index), ANALOG DRV, TRIO DTN, LOFI DUTY / CRSH, SAMPLE DRV, WHEEL DRV (and BRITE tilts its bars), PHYS STRC, ACID DIST, STRINGS SHP, MACRO TIMB, WSEQ XFADE, HYBRID M2 and the oscillators' shapes, FM6 the feedback's whole range; TERRAIN's radius never 0 (silence) |
| `SMP_BYTE(i)` | `SMP_DATA[i]` | a read by address, so a slot's zones (offsets from `SMP_DATA`) work wherever the slots lie |

**Macro impact** (`macro_impact.h`, from `clipper_cli impact`; `cl_macro_impact`): how much BRITE and TIMBR change
each factory sound, measured (the app shades the strip faders by it). Regenerate after a change to an engine:
`build/clipper_cli impact > firmware/port/macro_impact.h` (`tests/run_tests.sh` fails while it is stale).

**User slots** (`clipper_slots.c`, included by `clipper_core.c`): six slots of 0x14000 bytes, as the FM-1's flash (it has four).
`cl_slot_import` reads a WAV (PCM 8-32 bit or float, any rate; stereo mixed) into a sample (IMA ADPCM at 22.05 kHz,
the FM-1's format, up to 7.3 s) or a wavetable (16 frames of 128 harmonics; Serum's `<!>` frame size or a guess);
`cl_slot_save` / `cl_slot_load` give the slot's bytes for the app to keep. Changing a slot silences the strips
playing user material.

## Tests

```bash
tools/port_gen.sh
```

```bash
cc -std=gnu11 -O2 -Wall -Wextra -Werror -Ifirmware/port -Ifirmware/port/gen -Ifirmware/src -Ifirmware/hal -o build/clipper_cli firmware/port/clipper_core.c tests/port/clipper_cli.c -lm -lpthread
```

```bash
build/clipper_cli check build/port
```

`check` plays every engine and factory sound (a WAV per engine), and checks MIDI routing, octaves, every parameter,
CCs, program change, the arpeggiator on every strip, MIDI clock, WAVE on two strips, state and patches, and the load
of four strips playing chords. `threads [SECS]` runs a real-time audio thread with MIDI and control threads, then
stalls the audio. `midi IN.mid OUT.wav` renders a standard MIDI file (channels 1–4 → strips 1–4).
`tests/run_tests.sh` runs all of these (and under ASan + UBSan) and checks that `gen/` is up to date.
