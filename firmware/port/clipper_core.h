/* SPDX-License-Identifier: GPL-3.0-only */
/* Clipper for Android: the C interface of the synth core (firmware/port/clipper_core.c). The only header the app
 * needs. Four strips, each a whole Clipper instrument (engine, sound, voices, effects, arpeggiator) on its own MIDI
 * channel; the master effects shared.
 *
 * Threads: control calls (everything below except cl_render and cl_midi) are serialised inside the core and may
 * take tens of milliseconds (a new sound): call them from one control thread, never from the audio callback.
 * cl_render runs on the audio thread and never waits on a control call. cl_midi may be called from any thread
 * (MIDI threads); it never waits on a control call either.
 *
 * Parameters are addressed by index into a list the core publishes (cl_param_count, cl_param_key): the app looks
 * its keys up once by name ("LEVEL", "MAC1", "E0", ...), so the list may grow without breaking it. */
#ifndef CLIPPER_CORE_H
#define CLIPPER_CORE_H
#include <stddef.h>
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif

#define CL_STRIPS 4
#define CL_RATE 44100            /* the core renders at this rate: let the audio system resample */

/* ---- life */
int cl_init(uint32_t seed);      /* seed 0: as the FM-1; else deterministic (tests). Returns 0. Once. */
void cl_audio_running(int on);   /* the audio stream is open (1) or closed (0) */
void cl_render(float *out, uint32_t frames);   /* interleaved stereo, any frame count, about +-1 */
void cl_tick(void);              /* every ~10 ms on the control thread: wavetables, program changes */

/* ---- MIDI in: one complete message (status first; running status resolved by the caller) */
void cl_midi(const uint8_t *msg, uint32_t len);
void cl_all_notes_off(void);
void cl_reset(void);             /* control: everything as at the start (sounds, channels, master) */
uint32_t cl_midi_activity(int channel);   /* messages seen on a channel (0..15; 16: the keys) since start, for lights */
void cl_keys(int strip, int note, int velocity); /* the screen's keyboard: note-on to `strip` if on CL_KEYS; off
                                                   (velocity 0) to every strip on CL_KEYS; any thread */
void cl_play(int strip, int note, int velocity);   /* a note to one strip, whatever its channel (the SOUND page) */

/* ---- strips: engine and sound */
int cl_engines(void);                            /* 23 */
const char *cl_engine_name(int e);
int cl_presets(int e);                           /* the engine's factory sounds */
const char *cl_preset_name(int e, int p);
int cl_macro_impact(int e, int p);               /* how much BRITE (bits 0-1) and TIMBR (2-3) change the sound: 0 not
                                                  * audibly, 1 a little, 2 clearly (macro_impact.h, measured) */
int cl_bank_size(void);                          /* every factory sound by kind (BASS KEYS ...): the browser */
int cl_bank_engine(int i);
int cl_bank_preset(int i);
const char *cl_bank_kind(int i);
int cl_engine(int strip);
int cl_preset(int strip);
void cl_set_engine(int strip, int e);            /* its first sound */
void cl_set_preset(int strip, int p);            /* a sound of the strip's engine */
void cl_set_sound(int strip, int e, int p);      /* engine and sound together; the strip card's macros, drive, sends
                                                  * and insert mix stay as they are (as do level, pan, filter) */
void cl_strip_reset(int strip);                  /* RST: the strip card's faders as the sound sets them, pan and
                                                  * filter centred; the sound itself, level and mute stay */
void cl_engine_reset(int strip);                 /* the engine's values (E0-E7) back to the sound's own */

/* ---- strips: MIDI */
#define CL_KEYS 17                               /* a strip's channel: the screen's keyboard (not MIDI) */
int cl_channel(int strip);                       /* 1..16, 0 = off, CL_KEYS */
void cl_set_channel(int strip, int ch);
int cl_octave(int strip);                        /* -3..3 */
void cl_set_octave(int strip, int oct);

/* ---- parameters of a strip (labels and ranges may depend on its engine and settings) */
typedef struct {
    int32_t min, max, def;
    int bipolar;                                 /* centred (min == -max roughly, or dB around the middle) */
    int enumerated;                              /* values have names (cl_param_text) */
} cl_param_info_t;
int cl_param_count(void);
const char *cl_param_key(int i);                 /* stable name for the app: "LEVEL", "MAC1", "E0" .. */
int cl_param_find(const char *key);              /* -1 none */
void cl_param_info(int strip, int i, cl_param_info_t *out);
const char *cl_param_label(int strip, int i);    /* the firmware's short label ("BRITE", the engine's "CUT") */
const char *cl_param_text(int strip, int i, int32_t v);   /* the value as the FM-1 shows it, with its unit */
int32_t cl_get(int strip, int i);
int cl_mod_dest_ok(int strip, int v);            /* matrix destination v (M_n_DST's value) acts on the strip's engine:
                                                  * 0 for an engine value the matrix cannot move (a list, unnamed) */
void cl_set(int strip, int i, int32_t v);        /* clamped */
int cl_param_cc(int i);                          /* the CC that sets it on the strip's channel, -1 none */

/* ---- master */
int cl_master_count(void);
const char *cl_master_key(int i);
int cl_master_find(const char *key);
void cl_master_info(int i, cl_param_info_t *out);
const char *cl_master_label(int i);
const char *cl_master_text(int i, int32_t v);
int32_t cl_master_get(int i);
void cl_master_set(int i, int32_t v);

/* ---- what the screen follows */
uint32_t cl_changes(int strip);                  /* counters: re-read a strip when its counter moves */
uint32_t cl_master_changes(void);
int32_t cl_meter(int strip);                     /* peak since the last call, 0..32767 */
int cl_voices(int strip);                        /* voices sounding */
int32_t cl_load(void);                           /* render load, % (smoothed) */
int32_t cl_load_peak(void);                      /* worst recent, % (decays) */
uint32_t cl_shed(void);                          /* voices given up for load, since start */

/* ---- state: versioned blobs (0 = refused) */
size_t cl_state_size(void);
size_t cl_state_save(uint8_t *buf, size_t cap);
int cl_state_load(const uint8_t *buf, size_t len);         /* 0 ok, < 0 refused (nothing changed) */
size_t cl_strip_patch_size(void);
size_t cl_strip_patch_save(int strip, uint8_t *buf, size_t cap);
int cl_strip_patch_load(int strip, const uint8_t *buf, size_t len);   /* keeps the strip's channel, octave, mute */

/* ---- the user slots USR1..6 (0..5): SAMPLE's SET and GRAIN's SRC, WAVE's TABL. Control calls. */
#define CL_SLOTS 6
#define CL_SLOT_EMPTY 0
#define CL_SLOT_SAMPLE 1
#define CL_SLOT_WAVETABLE 2
/* a WAV file (PCM 8-32 bit or float, any channels) into slot k: kind CL_SLOT_SAMPLE (22050 Hz ADPCM, up to ~7.3 s,
 * its root from a note in the name, "pad_C3.wav", else C4; loop: held notes loop) or CL_SLOT_WAVETABLE (single
 * cycles, Serum's 2048 points a frame, or one cycle). 0 done, 1 done but shortened to fit; -1 not a WAV it reads,
 * -2 not a wavetable, -3 slots unusable here, -4 too short, -5 out of memory, -6 refused by the firmware */
int cl_slot_import(int k, const uint8_t *wav, size_t len, const char *name, int kind, int loop);
int cl_slot_kind(int k);
const char *cl_slot_name(int k);                 /* (shared buffer: copy it) */
int cl_slot_seconds_x10(int k);                  /* a sample's length, tenths of a second */
int cl_slot_loop(int k);
int cl_slot_root(int k);                         /* a sample's root note (C4 = 60), else -1 */
size_t cl_slot_size(void);                       /* a slot's image, to keep it in a file */
size_t cl_slot_save(int k, uint8_t *buf, size_t cap);   /* 0: empty */
int cl_slot_load(int k, const uint8_t *img, size_t len);   /* 0 done */
int cl_slot_set(int k, int root, int loop);      /* a sample's root note and loop */
void cl_slot_clear(int k);
int cl_slot_value(int k, int kind);              /* the value of SAMPLE's SET / GRAIN's SRC (CL_SLOT_SAMPLE) or WAVE's
                                                  * TABL (CL_SLOT_WAVETABLE) that plays slot k; -1: none */

#ifdef __cplusplus
}
#endif
#endif
