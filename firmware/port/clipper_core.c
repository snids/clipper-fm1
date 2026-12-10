/* SPDX-License-Identifier: GPL-3.0-only */
/* Clipper for Android: the synth core. One compilation unit: the port's configuration, the stand-ins for the FM-1's
 * hardware, the firmware's own sources (firmware/src, unchanged but for #ifndef hooks whose default is the FM-1's
 * behaviour), then the interface of clipper_core.h.
 *
 * The FM-1                     the port
 * main loop (panel, UI)        control calls, serialised by ctl_lock; the app calls them from one control thread
 * audio ISR (mix_block)        cl_render on the audio thread; it takes audio_lock (held by the control side only
 *                              where the firmware turns interrupts off: fm1_irq_off) and never ctl_lock
 * USB / TRS MIDI ISRs          cl_midi on any thread: it fills the firmware's MIDI queue under midi_lock (several
 *                              producers now); the render reads the queue, as the ISR did
 * the ISR preempts the loop    both run at once on different cores: real fences (RING_PUBLISH / RING_ACQUIRE)
 * Lock order: ctl_lock -> audio_lock (fm1_irq_off) -> midi_lock, ctl_lock -> midi_lock; never the reverse.
 *
 * Strips: the firmware's synth parts (NPART 4), each its own engine, sound, voices, effects and arpeggiator. A strip
 * listens on its MIDI channel (any, several strips may share one); cl_midi rewrites each message to the internal
 * channel k of strip k (core.h PORT_STRIPS: midi_track) and transposes its notes by the strip's octave. */
#define HOST 1
#define PORT 1
#define CLIPPER_SYNTH 1
#define PORT_STRIPS 1
#define NPART 4
#ifndef NVOICE
#define NVOICE 8                 /* voices per strip */
#endif
#ifndef VOICE_BUDGET
#define VOICE_BUDGET 32          /* voices sounding at once, all strips: every strip its 8 (the tablet: 13 % load, 15 % peak with 16) */
#endif
#define WT_CACHES NPART          /* WAVE: each strip its own band-limited table */
#define PORT_TIMBRE 1            /* TIMBR on every engine (core.h, the engines) */
#define SMP_SEL_MIN 0            /* SAMPLE's SET and GRAIN's SRC offer the user slots USR1..6 too (clipper_slots.c) */
#define SMP_BYTE(i) (*(const uint8_t *)((uintptr_t)SMP_DATA + (uintptr_t)(i)))   /* (a slot: past SMP_DATA) */
#define FELUCCA_UAC 0
#define FELUCCA_ARRANGER 1        /* (the panel code expects it; the song never runs) */
#include <math.h>
#include <pthread.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>
#include <time.h>
#include <stdatomic.h>
#include "clipper_core.h"

#define RING_PUBLISH() __atomic_thread_fence(__ATOMIC_SEQ_CST)
#define RING_ACQUIRE() __atomic_thread_fence(__ATOMIC_ACQUIRE)

static pthread_mutex_t ctl_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_mutex_t midi_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_mutex_t audio_lock;                 /* recursive (cl_init): firmware code may nest fm1_irq_off */
static __thread int cl_on_audio;                   /* this thread is in cl_render */

#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wall"
#pragma GCC diagnostic ignored "-Wextra"
#pragma GCC diagnostic ignored "-Wunused-function"
#pragma GCC diagnostic ignored "-Wunused-variable"
#pragma GCC diagnostic ignored "-Wunused-parameter"
#pragma GCC diagnostic ignored "-Wsign-compare"
#pragma GCC diagnostic ignored "-Wmissing-field-initializers"
#pragma GCC diagnostic ignored "-Wimplicit-fallthrough"
#pragma GCC diagnostic ignored "-Wpointer-arith"
#pragma GCC diagnostic ignored "-Wtype-limits"
#pragma GCC diagnostic ignored "-Wmisleading-indentation"
#pragma GCC diagnostic ignored "-Wpedantic"
#pragma GCC diagnostic ignored "-Wint-to-pointer-cast"
#pragma GCC diagnostic ignored "-Wimplicit-function-declaration"
#ifdef __clang__
#pragma clang diagnostic ignored "-Weverything"
#endif

#define __attribute__(x)                           /* (the FM-1's sections and alignments: none here) */
#define memset felucca_memset
#define memcpy felucca_memcpy
#define memcmp felucca_memcmp
#include "felucca_tables.h"
#include "libc.c"
#undef memset
#undef memcpy
#undef memcmp

/* ---- stand-ins for the FM-1 (after tests/hostsim.c and tests/ui_pages_test.c) */
static struct { volatile uint32_t notes, buttons; } fm1_in;
static void fm1_irq_off(void) { if (!cl_on_audio) pthread_mutex_lock(&audio_lock); }
static void fm1_irq_on(void) { if (!cl_on_audio) pthread_mutex_unlock(&audio_lock); }
/* user sample / wavetable slots: RAM, filled by the app (clipper_slots.c) */
#define SMP_NSLOTS 6             /* USR1-6 (eng_sample.c: USR5-6 after the sets in SET / SRC, after USR4 in TABL) */
#define SMP_XNAMES , "USR5", "USR6"
#define WT_XNAMES , "USR5", "USR6"
static uint8_t cl_slots[SMP_NSLOTS][0x14000u];
#define SMP_USER_XIP(k) ((const uint8_t *)cl_slots[(uint32_t)(k) % SMP_NSLOTS])
#include "core.h"
#include "cpu1.h"
/* one core: every voice renders here (voice.c falls back when core 1 is off) */
static int cpu1_run(cpu1_job_t fn, uint32_t arg) { (void)fn; (void)arg; return 0; }
static int cpu1_wait(void) { return 0; }
static int cpu1_on(void) { return 0; }
static uint32_t cpu1_ticks(void) { return 0; }
#include "engines.c"
#include "drums.c"
#include "params.c"
#include "voice.c"
#include "slicer.c"
#include "fx.c"
static void fm1_delay_ms(uint32_t ms) { (void)ms; }
#include "usb.c"
#include "midi_uart.c"
#include "arranger.c"
#include "seq.c"
/* the panel UI: never driven; its helpers (the sound loader, the engine switch, the sound list by kind) are called
 * directly. Its hardware and storage, as tests/ui_pages_test.c stands them in */
static void lcd_sync(void) {}
static void lcd_blit(uint32_t x, uint32_t y, uint32_t w, uint32_t h, const uint16_t *p) { (void)x, (void)y, (void)w, (void)h, (void)p; }
#include "gfx.c"
static void lcd_fill(uint32_t x, uint32_t y, uint32_t w, uint32_t h, uint16_t c) { (void)x, (void)y, (void)w, (void)h, (void)c; }
static uint32_t cl_tick_clock;                     /* the clock when a test seed is given: a counter */
static uint32_t cl_seeded;
static uint32_t fm1_ticks(void)
{
    if (cl_seeded)
        return cl_tick_clock += 7919u;
    {
        struct timespec ts;
        clock_gettime(CLOCK_MONOTONIC, &ts);
        return (uint32_t)((uint64_t)ts.tv_sec * 24000000u + (uint64_t)ts.tv_nsec * 24u / 1000u);
    }
}
#define FM1_TICKS_PER_US 24u
static int32_t fm1_enc_take(uint32_t e) { (void)e; return 0; }
static uint8_t fm1_led[16], fm1_led_dim[16], fm1_led_bg[16];
static volatile uint16_t fm1_led_bg_ns;
#define FM1_NCOL 16u
static const int8_t FM1_KEYMAP[5][16];
static void fm1_led_key(uint32_t id, int on) { (void)id, (void)on; }
static uint32_t fm1_input_edges(int x) { (void)x; return 0; }
static uint32_t fm1_input_note_edges(void) { return 0; }
static void fm1_wdt_feed(void) {}
static int32_t fm1_adc_read(int c) { (void)c; return -1; }
static struct { uint32_t magic, stage, page, home, ui_frames; } felucca_dbg;
#define FELUCCA_ICONS 1
#define SCOPE_N 512u
static int16_t scope_buf[SCOPE_N], scope_bufr[SCOPE_N];
static uint32_t scope_w;
#include "panel.c"
#include "ui.c"
static int project_used(uint32_t i) { (void)i; return 0; }
static void project_save(uint32_t i) { (void)i; }
static void project_load(uint32_t i) { (void)i; }
static void arrangement_save(void) {}
static uint32_t arrangement_ready(void) { return 0; }
static void arrangement_apply(uint32_t s) { (void)s; }
static uint32_t section_bars(uint32_t s) { (void)s; return 1; }
static void song_backup(void) {}
static void song_restore(void) {}
static void section_store(uint32_t s) { (void)s; }
static void section_load(uint32_t s) { (void)s; }
static int up_used(uint32_t k) { (void)k; return 0; }
static int up_load(uint32_t k) { (void)k; return -1; }
static int up_load_to(track_t *t, uint32_t k) { (void)t, (void)k; return -1; }
static uint32_t up_count(void) { return 0; }
static uint32_t up_nth(uint32_t n) { return n; }
static uint32_t up_rank(uint32_t s) { return s; }
static void up_name(uint32_t k, char *b) { (void)k; b[0] = 0; }
static void up_slot_label(char *b, uint32_t k) { fmt_int(b, (int32_t)k + 1); }
static void up_ui(uint32_t op, uint32_t k) { (void)op, (void)k; }
static void settings_save(void) {}
#include "ui_song.c"
#include "ui_studio.c"
#include "icons.c"
#include "ui_draw.c"
#include "ui_vis.c"
#include "ui_layers.c"
#include "ui_menu.c"
#include "ui_input.c"
#pragma GCC diagnostic pop

_Static_assert(NPART == CL_STRIPS, "clipper_core.h CL_STRIPS");
_Static_assert(FS == CL_RATE, "clipper_core.h CL_RATE");

/* ======================================================================== the port's state */
static int cl_ready;
static volatile int cl_running;
static int8_t cl_ch[NPART];                        /* 1..16, 0 off, CL_KEYS the screen's keyboard */
static int8_t cl_oct[NPART];
static uint8_t cl_held[NPART][128];                /* per strip and incoming note: the note played + 1 */
static uint8_t cl_bank[NPART];                     /* CC 0: the bank of the next program change */
static atomic_uint cl_pc_req[NPART];               /* a program change to apply (cl_tick): 1 + bank * 128 + program */
static atomic_uint cl_chg[NPART], cl_mchg;
static atomic_uint cl_act[17];                     /* (16: the screen's keyboard) */
static int32_t cl_blk[2u * CTL];
static uint32_t cl_blk_pos = CTL;
static uint32_t cl_ms_frac;
static int32_t cl_load_avg, cl_load_pk, cl_load_last;   /* % x 256 */
static uint64_t cl_last_render_ns;
static uint32_t cl_shed_n, cl_shed_wait;

static void bump(int strip) { atomic_fetch_add(&cl_chg[strip], 1u); }
static int strip_ok(int s) { return s >= 0 && s < NPART; }

/* ======================================================================== life */
static void cl_defaults(void)                     /* felucca_init, without the panel, the flash and the project */
{
    uint32_t i;
    for (i = 0; i < G_COUNT; i++)
        song.g[i] = GP[i].def;
    fm6_init();
    for (i = 0; i < NTRK; i++) {
        track_t *t = &trk[i];
        track_defaults(t);
        if (i < NPART) {
            static const uint8_t DEF[NPART][2] = {{ENGI_HYBRID, 0}, {1, 0}, {ENGI_JUNO, 0}, {ENGI_ACID, 0}};
            uint32_t k;
            set_engine_of(t, DEF[i][0]);
            apply_preset_to(t, DEF[i][1]);
            t->engine = t->eng_req;                /* (at once: a fade under way ends, its voices with it, or the */
            t->xf_on = 0;                          /* render would play the new engine with the old one's values, */
            t->xf = 0;                             /* pe_old: cl_reset after a sound change) */
            t->xf_snd = 0;
            for (k = 0; k < 8u; k++)
                t->pe_old[k] = t->p[P_E0 + k];
            for (k = 0; k < NVOICE; k++) {
                t->v[k].active = t->v[k].gate = 0;
                t->v[k].stage = 0;
                t->v[k].env = t->v[k].env_out = 0;
            }
        }
    }
    song.sel = 0;
    song.master_q12 = 2048;
    song.g[G_SYNC] = 1;                            /* the tempo and PLAY / STOP from MIDI (cl_midi: USB) */
    tune_build();
    for (i = 0; i < NPART; i++) {
        cl_ch[i] = (int8_t)(i + 1);
        cl_oct[i] = 0;
    }
}

static tune_t cl_tune0;                            /* the tuning and bend range at the start (cl_reset) */
static uint8_t cl_bend0;

static void slots_init(void);
int cl_init(uint32_t seed)
{
    pthread_mutexattr_t a;
    if (cl_ready)
        return 0;
    pthread_mutexattr_init(&a);
    pthread_mutexattr_settype(&a, PTHREAD_MUTEX_RECURSIVE);
    pthread_mutex_init(&audio_lock, &a);
    pthread_mutexattr_destroy(&a);
    cl_seeded = seed;
    cl_tick_clock = seed;
    slots_init();
    cl_tune0 = tune_cfg;
    cl_bend0 = midi_bend;
    pthread_mutex_lock(&ctl_lock);
    cl_defaults();
    if (!bank_ready)
        bank_resolve();
    cl_ready = 1;
    pthread_mutex_unlock(&ctl_lock);
    return 0;
}

void cl_audio_running(int on) { cl_running = on; }

static uint64_t thread_ns(void)
{
    struct timespec ts;
    clock_gettime(CLOCK_THREAD_CPUTIME_ID, &ts);
    return (uint64_t)ts.tv_sec * 1000000000u + (uint64_t)ts.tv_nsec;
}
static uint64_t mono_ns(void)
{
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint64_t)ts.tv_sec * 1000000000u + (uint64_t)ts.tv_nsec;
}

/* sustained load only (a phone runs single callbacks slowly on a small core): smoothed over ~32 calls. Over 90 %:
 * a released voice (a tail) goes; at 100 % and over: shed_voice (a tail, else a held note) */
static void shed_check(uint32_t frames)
{
    uint32_t p, i;
    voice_t *best = 0;
    if (cl_shed_wait > frames) {
        cl_shed_wait -= frames;
        return;
    }
    cl_shed_wait = 0;
    if (cl_load_avg < 90 * 256)
        return;
    if (cl_load_avg >= 100 * 256) {
        shed_voice();
        cl_shed_n++;
        cl_shed_wait = HALF_FRAMES;
        return;
    }
    for (p = 0; p < NPART; p++)
        for (i = 0; i < NVOICE; i++) {
            voice_t *v = &trk[p].v[i];
            if (v->active && !v->gate && v->stage != 4u && (!best || v->env < best->env))
                best = v;
        }
    if (best) {
        voice_kill(best);
        cl_shed_n++;
    }
    cl_shed_wait = HALF_FRAMES;
}

void cl_render(float *out, uint32_t frames)
{
    uint64_t t0;
    uint32_t n = frames;
    if (!cl_ready) {
        memset(out, 0, (size_t)frames * 2u * sizeof(float));
        return;
    }
    cl_on_audio = 1;
    pthread_mutex_lock(&audio_lock);
    t0 = thread_ns();
    while (n) {
        uint32_t k;
        if (cl_blk_pos >= CTL) {
            mix_block(cl_blk, CTL);
            cl_blk_pos = 0;
            cl_ms_frac += CTL * 1000u;             /* fm1_ms: audio time, as TIMER4 counts it */
            fm1_ms += cl_ms_frac / FS;
            cl_ms_frac %= FS;
        }
        k = CTL - cl_blk_pos;
        if (k > n)
            k = n;
        for (uint32_t i = 0; i < k; i++) {
            out[0] = (float)cl_blk[2u * (cl_blk_pos + i)] * (1.0f / 32768.0f);
            out[1] = (float)cl_blk[2u * (cl_blk_pos + i) + 1u] * (1.0f / 32768.0f);
            out += 2;
        }
        cl_blk_pos += k;
        n -= k;
    }
    {
        uint64_t used = thread_ns() - t0, budget = (uint64_t)frames * 1000000000u / FS;
        int32_t pct = budget ? (int32_t)(used * 25600u / budget) : 0;   /* % x 256 */
        cl_load_last = pct;
        cl_load_avg += (pct - cl_load_avg) / 32;
        if (pct > cl_load_pk)
            cl_load_pk = pct;
        else
            cl_load_pk -= cl_load_pk / 512 + 1 > 0 ? cl_load_pk / 512 + 1 : 0;
        if (cl_load_pk < 0)
            cl_load_pk = 0;
        shed_check(frames);
    }
    pthread_mutex_unlock(&audio_lock);
    cl_on_audio = 0;
    cl_last_render_ns = mono_ns();
}

/* the main loop's services: WAVE's tables (under audio_lock: a table is never rebuilt under a block reading it),
 * FM6's patches, program changes */
void cl_tick(void)
{
    uint32_t s, guard;
    if (!cl_ready)
        return;
    pthread_mutex_lock(&ctl_lock);
    for (guard = 0; guard < 64u; guard++) {
        uint32_t c, busy = 0;
        fm1_irq_off();
        wt_service();
        for (c = 0; c < WT_CACHES; c++)
            busy |= wt_building[c] >= 0;
        fm1_irq_on();
        if (!busy)
            break;
    }
    fm1_irq_off();
    fm6_poll();                                    /* FM6: PTCH turned, a fade ended -> its patch (ui_input) */
    fm1_irq_on();
    for (s = 0; s < NPART; s++) {
        uint32_t pc = atomic_exchange(&cl_pc_req[s], 0u);
        if (pc && pc - 1u < NBANK && bank_pi[pc - 1u] != 0xFFu) {
            track_t *t = &trk[s];
            uint32_t e = BANK[pc - 1u].e % NENGINES;
            fm1_irq_off();
            if (e != t->eng_req)
                set_engine_of(t, e);
            apply_preset_to(t, bank_pi[pc - 1u]);
            fm1_irq_on();
            bump((int)s);
        }
    }
    midi_pc_req = 0;                               /* (the firmware's own: the port takes them per strip) */
    syn_morph_req = -1;
    pthread_mutex_unlock(&ctl_lock);
}

/* ======================================================================== MIDI */
static void q_push(uint32_t pkt)                   /* (midi_lock held) */
{
    if (mi_w - mi_r < MQ) {
        midi_in_q[mi_w % MQ] = pkt;
        RING_PUBLISH();
        mi_w++;
    }
}
static uint32_t pkt_of(uint32_t st, uint32_t d1, uint32_t d2)   /* a USB-MIDI packet, cable 0 */
{
    return (st >> 4) | st << 8 | (d1 & 127u) << 16 | (d2 & 127u) << 24;
}
static void strip_release(uint32_t s)              /* (midi_lock held) every note the strip holds from MIDI */
{
    uint32_t n;
    for (n = 0; n < 128u; n++)
        if (cl_held[s][n]) {
            q_push(pkt_of(0x80u | s, cl_held[s][n] - 1u, 64u));
            cl_held[s][n] = 0;
        }
}

/* (midi_lock held) a channel message to every strip listening on `match` (a channel 1..16, or CL_KEYS) */
static void to_strip(uint32_t s, uint32_t ty, uint32_t d1, uint32_t d2)
{
    {
        if (ty == 0x90u && !d2)
            ty = 0x80u;                            /* (velocity 0: a note-off) */
        switch (ty) {
        case 0x90u: {
            int32_t nt = clamp((int32_t)d1 + cl_oct[s] * 12, 0, 127);
            if (cl_held[s][d1])                    /* (the same key again: its note first let go) */
                q_push(pkt_of(0x80u | s, cl_held[s][d1] - 1u, 64u));
            cl_held[s][d1] = (uint8_t)(nt + 1);
            q_push(pkt_of(0x90u | s, (uint32_t)nt, d2));
            break;
        }
        case 0x80u:
            if (cl_held[s][d1]) {
                q_push(pkt_of(0x80u | s, cl_held[s][d1] - 1u, d2));
                cl_held[s][d1] = 0;
            }
            break;
        case 0xA0u:
            q_push(pkt_of(0xA0u | s, cl_held[s][d1] ? cl_held[s][d1] - 1u : (uint32_t)clamp((int32_t)d1 + cl_oct[s] * 12, 0, 127), d2));
            break;
        case 0xB0u:
            if (d1 == 120u || d1 == 123u)
                strip_release(s);
            if (d1 == 0u)
                cl_bank[s] = (uint8_t)d2;
            q_push(pkt_of(0xB0u | s, d1, d2));
            bump((int)s);
            break;
        case 0xC0u:
            atomic_store(&cl_pc_req[s], 1u + (uint32_t)cl_bank[s] * 128u + d1);
            break;
        default:                                   /* pressure, pitch bend */
            q_push(pkt_of(ty | s, d1, d2));
            break;
        }
    }
}
/* (`only`: that strip alone, if it listens on `match`; -1: every strip on `match`) */
static void to_strips(int8_t match, int only, uint32_t ty, uint32_t d1, uint32_t d2)
{
    uint32_t s;
    for (s = 0; s < NPART; s++)
        if (cl_ch[s] == match && (only < 0 || (uint32_t)only == s))
            to_strip(s, ty, d1, d2);
}

void cl_midi(const uint8_t *m, uint32_t len)
{
    uint32_t st, ty, ch, d1, d2;
    if (!cl_ready || !m || !len)
        return;
    st = m[0];
    if (st >= 0xF8u) {                             /* clock, START, CONTINUE, STOP */
        if (st == 0xF8u || st == 0xFAu || st == 0xFBu || st == 0xFCu) {
            pthread_mutex_lock(&midi_lock);
            q_push(0xFu | st << 8);
            pthread_mutex_unlock(&midi_lock);
        }
        return;
    }
    if (st < 0x80u || st >= 0xF0u)
        return;                                    /* (SysEx, system common: none taken) */
    ty = st & 0xF0u;
    ch = st & 15u;
    d1 = len > 1u ? m[1] & 127u : 0u;
    d2 = len > 2u ? m[2] & 127u : 0u;
    atomic_fetch_add(&cl_act[ch], 1u);
    pthread_mutex_lock(&midi_lock);
    to_strips((int8_t)(ch + 1u), -1, ty, d1, d2);
    pthread_mutex_unlock(&midi_lock);
}

/* the SOUND page's keyboard: a note to one strip, whatever its channel (velocity 0: let go). Any thread. */
void cl_play(int strip, int note, int velocity)
{
    if (!cl_ready || !strip_ok(strip) || note < 0 || note > 127)
        return;
    pthread_mutex_lock(&midi_lock);
    to_strip((uint32_t)strip, velocity > 0 ? 0x90u : 0x80u, (uint32_t)note, (uint32_t)clamp(velocity, 0, 127));
    pthread_mutex_unlock(&midi_lock);
}

/* the screen's keyboard: a note-on to `strip` alone, if its channel is CL_KEYS (another strip on KEYS does not play
   it); a note-off (velocity 0) to every strip on CL_KEYS, so a key let go after another strip is chosen does not
   stick. What other strips hold (the arpeggiator's HOLD) is left alone. Any thread, as cl_midi. */
void cl_keys(int strip, int note, int velocity)
{
    if (!cl_ready || note < 0 || note > 127)
        return;
    if (velocity > 0 && (!strip_ok(strip) || cl_ch[strip] != CL_KEYS))
        return;                                    /* (the chosen strip is not on KEYS: nothing plays) */
    atomic_fetch_add(&cl_act[16], 1u);
    pthread_mutex_lock(&midi_lock);
    if (velocity > 0)
        to_strips(CL_KEYS, strip, 0x90u, (uint32_t)note, (uint32_t)clamp(velocity, 0, 127));
    else
        to_strips(CL_KEYS, -1, 0x80u, (uint32_t)note, 0u);
    pthread_mutex_unlock(&midi_lock);
}

/* everything as at the start (cl_init): the four default sounds, channels 1-4, the master; what sounds is let go */
void cl_reset(void)
{
    uint32_t s;
    if (!cl_ready)
        return;
    pthread_mutex_lock(&ctl_lock);
    fm1_irq_off();
    pthread_mutex_lock(&midi_lock);               /* (lock order: audio_lock, then midi_lock: cl_midi takes midi_lock alone) */
    for (s = 0; s < NPART; s++)
        memset(cl_held[s], 0, sizeof cl_held[s]);
    for (s = 0; s < NTRK; s++)
        memset(trk[s].ms, 0, sizeof trk[s].ms);
    tune_cfg = cl_tune0;                           /* (cl_defaults builds the tuning from it) */
    midi_bend = cl_bend0;
    cl_defaults();
    pthread_mutex_unlock(&midi_lock);
    panic_req = (uint8_t)((1u << NTRK) - 1u);
    part_ctl_reset();
    fm1_irq_on();
    for (s = 0; s < NPART; s++)
        bump((int)s);
    atomic_fetch_add(&cl_mchg, 1u);
    pthread_mutex_unlock(&ctl_lock);
}

void cl_all_notes_off(void)
{
    uint32_t s;
    if (!cl_ready)
        return;
    pthread_mutex_lock(&ctl_lock);
    pthread_mutex_lock(&midi_lock);
    for (s = 0; s < NPART; s++)
        memset(cl_held[s], 0, sizeof cl_held[s]);
    pthread_mutex_unlock(&midi_lock);
    fm1_irq_off();
    panic_req = (uint8_t)((1u << NTRK) - 1u);
    part_ctl_reset();
    fm1_irq_on();
    pthread_mutex_unlock(&ctl_lock);
}

uint32_t cl_midi_activity(int c) { return c >= 0 && c <= 16 ? atomic_load(&cl_act[c]) : 0u; }

/* ======================================================================== sounds */
int cl_engines(void) { return NENGINES; }
const char *cl_engine_name(int e) { return e >= 0 && e < NENGINES ? N_ENGNAME[e] : ""; }
int cl_presets(int e) { return e >= 0 && e < NENGINES ? ENGINES[e]->npresets : 0; }
const char *cl_preset_name(int e, int p) { return p >= 0 && p < cl_presets(e) ? ENGINES[e]->presets[p].name : ""; }
int cl_bank_size(void) { return (int)NBANK; }
int cl_bank_engine(int i) { return i >= 0 && i < (int)NBANK ? BANK[i].e % NENGINES : 0; }
int cl_bank_preset(int i) { return i >= 0 && i < (int)NBANK && bank_pi[i] != 0xFFu ? bank_pi[i] : 0; }
const char *cl_bank_kind(int i) { return i >= 0 && i < (int)NBANK ? BANK_KIND[BANK[i].kind] : ""; }
int cl_engine(int s) { return strip_ok(s) ? trk[s].eng_req % NENGINES : 0; }
int cl_preset(int s) { return strip_ok(s) ? trk[s].preset : 0; }

/* what the strip card sets stays when the sound changes (the user's choice; the FM-1 loads the sound's own): the
 * macros, the drive, the sends, the insert's mix. Level, pan, the filter, mute and an arpeggiator the player started
 * stay anyway (ui.c param_kept, apply_preset_to). cl_strip_reset: the sound's own again */
static const uint8_t CL_KEEP[] = {P_MAC1, P_MAC2, P_MAC3, P_MAC4, P_DIST, P_CHOR, P_DLY, P_REV, P_IMIX};

void cl_set_sound(int s, int e, int p)
{
    track_t *t;
    int16_t kept[sizeof CL_KEEP];
    uint32_t k;
    if (!cl_ready || !strip_ok(s) || e < 0 || e >= NENGINES)
        return;
    t = &trk[s];
    pthread_mutex_lock(&ctl_lock);
    fm1_irq_off();                                 /* (the render never sees half a sound: microseconds) */
    for (k = 0; k < sizeof CL_KEEP; k++)
        kept[k] = t->p[CL_KEEP[k]];
    if ((uint32_t)e != t->eng_req)
        set_engine_of(t, (uint32_t)e);            /* (its defaults and first sound) */
    if (p >= 0 && p < ENGINES[e]->npresets)
        apply_preset_to(t, (uint32_t)p);
    for (k = 0; k < sizeof CL_KEEP; k++)
        t->p[CL_KEEP[k]] = kept[k];
    fm1_irq_on();
    bump(s);
    pthread_mutex_unlock(&ctl_lock);
}
void cl_set_engine(int s, int e) { cl_set_sound(s, e, 0); }

/* RST: the strip card's faders as the sound sets them when it loads (the macros, drive, sends, insert mix: ui.c
 * apply_preset_to's values, worked out here without loading it), pan and the filter in the middle; the sound itself
 * (its engine values, what SOUND edited, the arpeggiator), level and mute as they are */
void cl_strip_reset(int s)
{
    static const uint8_t FX_DEF[4] = {0, 24, 28, 36};   /* (as apply_preset_to) */
    int16_t q[P_COUNT];
    const engine_t *e;
    const preset_t *pr;
    track_t *t;
    uint32_t i;
    if (!cl_ready || !strip_ok(s))
        return;
    t = &trk[s];
    pthread_mutex_lock(&ctl_lock);
    e = ENGINES[t->eng_req % NENGINES];
    if (e->npresets) {
        pr = &e->presets[t->preset % e->npresets];
        for (i = 0; i < P_COUNT; i++)
            q[i] = i < P_E0 ? TP[i].def : t->p[i];
        q[P_VOICE] = pr->mono ? V_LEGATO : V_POLY;
        for (i = 0; i < 4u; i++)
            q[P_DIST + i] = (int16_t)(pr->fx[i] ? pr->fx[i] - 1 : FX_DEF[i]);
        q[P_DLY] = q[P_REV] = 0;                   /* (the factory sounds dry: apply_preset_to) */
        preset_extras(q, pr);
        fm1_irq_off();
        for (i = 0; i < sizeof CL_KEEP; i++)
            t->p[CL_KEEP[i]] = q[CL_KEEP[i]];
        t->p[P_PAN] = TP[P_PAN].def;
        t->p[P_TFLT] = TP[P_TFLT].def;
        fm1_irq_on();
    }
    bump(s);
    pthread_mutex_unlock(&ctl_lock);
}

/* the engine's eight values back to the sound's own (what loading it set), the rest of the strip as it is */
void cl_engine_reset(int s)
{
    track_t *t;
    const engine_t *e;
    uint32_t i;
    if (!cl_ready || !strip_ok(s))
        return;
    pthread_mutex_lock(&ctl_lock);
    t = &trk[s];
    e = ENGINES[t->eng_req % NENGINES];
    if (e->npresets) {
        fm1_irq_off();
        for (i = 0; i < 8u; i++)
            t->p[P_E0 + i] = (int16_t)e->presets[t->preset % e->npresets].e[i];
        fm1_irq_on();
        fm6_track_loaded(t);                       /* (FM6: PTCH's patch) */
    }
    bump(s);
    pthread_mutex_unlock(&ctl_lock);
}
void cl_set_preset(int s, int p) { if (strip_ok(s)) cl_set_sound(s, trk[s].eng_req % NENGINES, p); }

int cl_channel(int s) { return strip_ok(s) ? cl_ch[s] : 0; }
int cl_octave(int s) { return strip_ok(s) ? cl_oct[s] : 0; }
void cl_set_channel(int s, int ch)
{
    if (!strip_ok(s))
        return;
    pthread_mutex_lock(&midi_lock);
    strip_release((uint32_t)s);                    /* (what it held from the old channel) */
    cl_ch[s] = (int8_t)clamp(ch, 0, CL_KEYS);
    pthread_mutex_unlock(&midi_lock);
    bump(s);
}
void cl_set_octave(int s, int oct)
{
    if (!strip_ok(s))
        return;
    pthread_mutex_lock(&midi_lock);
    cl_oct[s] = (int8_t)clamp(oct, -3, 3);         /* (notes held keep their pitch: cl_held) */
    pthread_mutex_unlock(&midi_lock);
    bump(s);
}

/* ======================================================================== parameters */
typedef struct {
    const char *key;
    uint16_t id;
} cl_key_t;
#define K(k, id) {k, id}
#define MXK(n) K("M" #n "_SRC", P_M##n##SRC), K("M" #n "_DST", P_M##n##DST), K("M" #n "_AMT", P_M##n##AMT)
static const cl_key_t CL_P[] = {
    K("LEVEL", P_LEVEL), K("PAN", P_PAN), K("MUTE", P_MUTE),
    K("ATK", P_ATK), K("DEC", P_DEC), K("SUS", P_SUS), K("REL", P_REL),
    K("ENV_FLT", P_ED_FLT), K("ENV_PIT", P_ED_PIT), K("ENV_SHP", P_ED_SHP),
    K("LFO_RATE", P_LRATE), K("LFO_WAVE", P_LWAVE), K("LFO_PHASE", P_LPHASE), K("LFO_FADE", P_LFADE),
    K("LFO_PIT", P_LD_PIT), K("LFO_FLT", P_LD_FLT), K("LFO_SHP", P_LD_SHP), K("LFO_AMP", P_LD_AMP),
    K("ARP_MODE", P_AMODE), K("ARP_RATE", P_ARATE), K("ARP_OCT", P_AOCT), K("ARP_GATE", P_AGATE),
    K("ARP_SWING", P_ASWING), K("ARP_PROB", P_APROB), K("ARP_HOLD", P_AHOLD), K("ARP_ORDER", P_AORDER),
    K("SPICE", P_SPICE), K("DICE", P_DICE), K("ARP_LOOP", P_SLOOP),
    K("DIST", P_DIST), K("CHORUS", P_CHOR), K("DELAY", P_DLY), K("REVERB", P_REV), K("FILTER", P_TFLT),
    K("VOICE", P_VOICE), K("GLIDE", P_GLIDE), K("GLIDE_MODE", P_GLMODE), K("PRIO", P_PRIO), K("ALLOC", P_ALLOC),
    K("DETUNE", P_DETUNE), K("SPREAD", P_SPREAD), K("VINTAGE", P_VINT),
    K("VEL_FLT", P_VELF), K("FMODEL", P_FMODEL), K("MW_DST", P_MWDST), K("AT_DST", P_ATDST),
    K("L2_RATE", P_L2RATE), K("L2_WAVE", P_L2WAVE), K("L2_MODE", P_L2MODE),
    K("L3_RATE", P_L3RATE), K("L3_WAVE", P_L3WAVE), K("L3_MODE", P_L3MODE),
    K("E2_ATK", P_E2ATK), K("E2_DEC", P_E2DEC), K("E2_SUS", P_E2SUS), K("E2_REL", P_E2REL), K("E2_LOOP", P_E2LOOP),
    MXK(1), MXK(2), MXK(3), MXK(4), MXK(5), MXK(6), MXK(7), MXK(8), MXK(9), MXK(10), MXK(11), MXK(12),
    K("INS_TYPE", P_ITYPE), K("INS_A", P_IA), K("INS_B", P_IB), K("INS_C", P_IC), K("INS_MIX", P_IMIX),
    K("MS_RATE", P_MSRATE), K("MS_LEN", P_MSLEN), K("MS_SMTH", P_MSSMTH), K("MS_START", P_MSKEY),
    K("MAC1", P_MAC1), K("MAC2", P_MAC2), K("MAC3", P_MAC3), K("MAC4", P_MAC4),
    K("E0", P_E0), K("E1", P_E1), K("E2", P_E2), K("E3", P_E3), K("E4", P_E4), K("E5", P_E5), K("E6", P_E6), K("E7", P_E7),
};
#define CL_NP ((int)(sizeof CL_P / sizeof CL_P[0]))

enum { CM_VOLUME = G_COUNT, CM_TUNE_SYS, CM_TUNE_ROOT, CM_TUNE_A4, CM_BEND };   /* pseudo master values */
static const cl_key_t CL_M[] = {
    K("VOLUME", CM_VOLUME), K("TEMPO", G_BPM), K("SYNC", G_SYNC), K("FINE_TUNE", G_TUNE),
    K("TUNE_SYS", CM_TUNE_SYS), K("TUNE_ROOT", CM_TUNE_ROOT), K("TUNE_A4", CM_TUNE_A4), K("BEND_RANGE", CM_BEND),
    K("DLY_TIME", G_DTIME), K("DLY_FDBK", G_DFDBK), K("DLY_COLOR", G_DCOLOR), K("DLY_MIX", G_DMIX), K("DLY_MODE", G_DMODE),
    K("REV_TYPE", G_RTYPE), K("REV_SIZE", G_RSIZE), K("REV_DAMP", G_RDAMP), K("REV_PRE", G_RPRE),
    K("CHO_RATE", G_CRATE), K("CHO_DEPTH", G_CDEPTH),
    K("EQ_LOW", G_EQLOW), K("EQ_MID", G_EQMID), K("EQ_HIGH", G_EQHIGH), K("COMP", G_COMP),
    K("DJ_FILTER", G_FILT), K("DUST", G_DUST),
};
#define CL_NM ((int)(sizeof CL_M / sizeof CL_M[0]))
#undef K
#undef MXK

static const char *const N_TROOT[12] = {"C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"};
static const char *const N_PSYNC[2] = {"INT", "MIDI"};
static const param_desc_t CM_DESC[] = {
    {"VOL", F_PCT, 0, 4096, 2048, 0, 0},
    {"TUNE", F_ENUM, 0, TU_USER - 1, TU_EQUAL, N_TUNE, 0},
    {"ROOT", F_ENUM, 0, 11, 0, N_TROOT, 0},
    {"A4", F_INT, -40, 40, 0, 0, "Hz"},
    {"BEND", F_INT, 0, 24, 0, 0, "st"},
};
static const param_desc_t CM_SYNC_DESC = {"CLOCK", F_ENUM, 0, 1, 1, N_PSYNC, 0};

int cl_param_count(void) { return CL_NP; }
const char *cl_param_key(int i) { return i >= 0 && i < CL_NP ? CL_P[i].key : ""; }
int cl_param_find(const char *key)
{
    int i;
    for (i = 0; key && i < CL_NP; i++)
        if (!strcmp(CL_P[i].key, key))
            return i;
    return -1;
}
static void info_of(const param_desc_t *d, cl_param_info_t *o)
{
    o->min = d->min;
    o->max = d->max;
    o->def = d->def;
    o->bipolar = (d->min < 0 && d->min + d->max <= 1 && d->min + d->max >= -1) ||
                 d->fmt == F_CDB;                  /* (dB around the middle of the range: the EQ) */
    o->enumerated = d->fmt == F_ENUM && d->names;
}
static const param_desc_t *strip_desc(int s, int i)
{
    uint32_t id = CL_P[i].id;
    if (id >= P_M7SRC && id <= P_M12AMT && (id - P_M7SRC) % 3u == 1u)
        id = P_M1DST;                              /* (slots 7..12's destinations: the engine's names too, as 1..6's;
                                                    * params.c track_desc names 1..6 only) */
    return track_desc(&trk[s], id);
}

/* does matrix destination v act on the strip's engine (voice.c: PITCH .. LFO2 always; an engine value only if it has
 * a name, is no list of choices (an algorithm, a table, a model: the matrix leaves those) and has a range) */
int cl_mod_dest_ok(int s, int v)
{
    const engine_t *e;
    const param_desc_t *d;
    if (!strip_ok(s) || v <= MT_OFF || v >= MT_COUNT)
        return 0;
    if (v < MT_E1)
        return 1;
    e = ENGINES[trk[s].eng_req % NENGINES];
    d = &e->edit[v - MT_E1];
    return d->label && d->label[0] && d->label[0] != '-' && d->fmt != F_ENUM && !d->names && d->max > d->min;
}
void cl_param_info(int s, int i, cl_param_info_t *o)
{
    memset(o, 0, sizeof *o);
    if (!strip_ok(s) || i < 0 || i >= CL_NP)
        return;
    pthread_mutex_lock(&ctl_lock);
    info_of(strip_desc(s, i), o);
    pthread_mutex_unlock(&ctl_lock);
}
static char cl_txt[32];                            /* (the control thread's: valid until the next call) */
const char *cl_param_label(int s, int i)
{
    if (!strip_ok(s) || i < 0 || i >= CL_NP)
        return "";
    pthread_mutex_lock(&ctl_lock);
    str_cpy(cl_txt, strip_desc(s, i)->label ? strip_desc(s, i)->label : "", sizeof cl_txt);
    pthread_mutex_unlock(&ctl_lock);
    return cl_txt;
}
static void text_of(const param_desc_t *d, int32_t v)
{
    char val[24];
    const char *unit = "";
    val[0] = 0;
    if (d->fmt == F_ENUM && d->names) {
        int32_t k = clamp(v, d->min, d->max) - d->min;   /* (names from the minimum: P_FMODEL starts at 1) */
        str_cpy(val, d->names[k] ? d->names[k] : "", sizeof val);
        unit = d->unit ? d->unit : "";
    } else {
        param_format(d, v, val, &unit);
        if (d->unit && !unit[0])
            unit = d->unit;
    }
    str_cpy(cl_txt, val, sizeof cl_txt);
    if (unit[0]) {
        uint32_t n = str_len(cl_txt);
        if (n + 1u < sizeof cl_txt) {
            cl_txt[n] = ' ';
            str_cpy(cl_txt + n + 1u, unit, sizeof cl_txt - n - 1u);
        }
    }
}
const char *cl_param_text(int s, int i, int32_t v)
{
    if (!strip_ok(s) || i < 0 || i >= CL_NP)
        return "";
    pthread_mutex_lock(&ctl_lock);
    text_of(strip_desc(s, i), v);
    pthread_mutex_unlock(&ctl_lock);
    return cl_txt;
}
int32_t cl_get(int s, int i) { return strip_ok(s) && i >= 0 && i < CL_NP ? trk[s].p[CL_P[i].id] : 0; }

/* as the panel sets a value (ui_synth.c): the first envelope edit on FM6 needs nothing more; a change of the
 * engine's own values reaches the voices at the next block (the firmware reads p[] there) */
void cl_set(int s, int i, int32_t v)
{
    const param_desc_t *d;
    uint32_t id;
    if (!strip_ok(s) || i < 0 || i >= CL_NP)
        return;
    pthread_mutex_lock(&ctl_lock);
    id = CL_P[i].id;
    d = strip_desc(s, i);
    fm1_irq_off();
    trk[s].p[id] = (int16_t)clamp(v, d->min, d->max);
    if (id == P_VOICE || id == P_AMODE)
        panic_req |= (uint8_t)(1u << s);          /* (MONO / POLY, the arp off: release what sounds, as the panel) */
    if (id == P_AMODE)
        arp_snd[s] = (uint8_t)trk[s].p[P_AMODE];
    fm1_irq_on();
    bump(s);
    pthread_mutex_unlock(&ctl_lock);
}

int cl_param_cc(int i)
{
    uint32_t k, id;
    if (i < 0 || i >= CL_NP)
        return -1;
    id = CL_P[i].id;
    if (id >= P_MAC1 && id <= P_MAC4)
        return 16 + (int)(id - P_MAC1);            /* (seq.c: CC 16..19, the macros) */
    for (k = 0; k < NELEM(MIDI_CC_MAP); k++)
        if (MIDI_CC_MAP[k][1] == id)
            return MIDI_CC_MAP[k][0];
    return -1;
}

/* ---- master */
int cl_master_count(void) { return CL_NM; }
const char *cl_master_key(int i) { return i >= 0 && i < CL_NM ? CL_M[i].key : ""; }
int cl_master_find(const char *key)
{
    int i;
    for (i = 0; key && i < CL_NM; i++)
        if (!strcmp(CL_M[i].key, key))
            return i;
    return -1;
}
static const param_desc_t *master_desc(int i)
{
    uint32_t id = CL_M[i].id;
    if (id >= G_COUNT)
        return &CM_DESC[id - G_COUNT];
    if (id == G_SYNC)
        return &CM_SYNC_DESC;
    return &GP[id];
}
void cl_master_info(int i, cl_param_info_t *o)
{
    memset(o, 0, sizeof *o);
    if (i >= 0 && i < CL_NM)
        info_of(master_desc(i), o);
}
const char *cl_master_label(int i) { return i >= 0 && i < CL_NM && master_desc(i)->label ? master_desc(i)->label : ""; }
const char *cl_master_text(int i, int32_t v)
{
    if (i < 0 || i >= CL_NM)
        return "";
    pthread_mutex_lock(&ctl_lock);
    if (CL_M[i].id == CM_TUNE_A4) {
        fmt_int(cl_txt, 440 + clamp(v, -40, 40));
        str_cpy(cl_txt + str_len(cl_txt), " Hz", 4);
    } else if (CL_M[i].id == CM_BEND && v == 0) {
        str_cpy(cl_txt, "AUTO", sizeof cl_txt);
    } else if (CL_M[i].id == CM_VOLUME) {
        fmt_int(cl_txt, (clamp(v, 0, 4096) * 100 + 2048) / 4096);
        str_cpy(cl_txt + str_len(cl_txt), " %", 3);
    } else if (CL_M[i].id == G_BPM) {
        fmt_int(cl_txt, v);
        str_cpy(cl_txt + str_len(cl_txt), " BPM", 5);
    } else {
        text_of(master_desc(i), v);
    }
    pthread_mutex_unlock(&ctl_lock);
    return cl_txt;
}
int32_t cl_master_get(int i)
{
    uint32_t id;
    if (i < 0 || i >= CL_NM)
        return 0;
    id = CL_M[i].id;
    switch (id) {
    case CM_VOLUME: return (int32_t)song.master_q12;
    case CM_TUNE_SYS: return tune_cfg.sys;
    case CM_TUNE_ROOT: return tune_cfg.root;
    case CM_TUNE_A4: return tune_cfg.a4;
    case CM_BEND: return midi_bend;
    case G_SYNC: return song.g[G_SYNC] ? 1 : 0;
    default: return song.g[id];
    }
}
static void master_put(uint32_t id, int32_t v)     /* (ctl_lock held) */
{
    switch (id) {
    case CM_VOLUME: song.master_q12 = (uint32_t)v; break;
    case CM_TUNE_SYS: tune_cfg.sys = (uint8_t)v; tune_build(); break;
    case CM_TUNE_ROOT: tune_cfg.root = (uint8_t)v; tune_build(); break;
    case CM_TUNE_A4: tune_cfg.a4 = (int8_t)v; tune_build(); break;
    case CM_BEND: midi_bend = (uint8_t)v; break;
    case G_SYNC: song.g[G_SYNC] = (int16_t)(v ? 1 : 0); break;   /* (1: USB, cl_midi's clock) */
    default: song.g[id] = (int16_t)v; break;
    }
}
void cl_master_set(int i, int32_t v)
{
    const param_desc_t *d;
    if (i < 0 || i >= CL_NM)
        return;
    pthread_mutex_lock(&ctl_lock);
    d = master_desc(i);
    master_put(CL_M[i].id, clamp(v, d->min, d->max));
    atomic_fetch_add(&cl_mchg, 1u);
    pthread_mutex_unlock(&ctl_lock);
}

/* ======================================================================== the screen */
uint32_t cl_changes(int s) { return strip_ok(s) ? atomic_load(&cl_chg[s]) : 0u; }
uint32_t cl_master_changes(void) { return atomic_load(&cl_mchg); }
int32_t cl_meter(int s)
{
    int32_t pk;
    if (!strip_ok(s))
        return 0;
    pk = trk[s].peak;                              /* (fx.c: the part's peak, the render keeps the largest) */
    trk[s].peak = 0;
    return clamp(pk, 0, 32767);
}
int cl_voices(int s)
{
    int n = 0, i;
    if (!strip_ok(s))
        return 0;
    for (i = 0; i < NVOICE; i++)
        n += trk[s].v[i].active && trk[s].v[i].stage != 4u;
    return n;
}
int32_t cl_load(void) { return cl_load_avg / 256; }
int32_t cl_load_peak(void) { return cl_load_pk / 256; }
uint32_t cl_shed(void) { return cl_shed_n; }

/* ======================================================================== state */
/* little-endian, versioned. A strip record: engine, preset, channel, octave, P_COUNT values, the MOD SEQ. The
 * engine's patch (HYBRID, FMX, FM6) follows from its PTCH value, as on the FM-1 (no patch editor here yet) */
#define ST_MAGIC 0x53504C43u                       /* "CLPS" */
#define PP_MAGIC 0x50504C43u                       /* "CLPP" */
#define ST_VERSION 1u
#define REC_SIZE (4u + 2u * P_COUNT + MSEQ_LANES * MSEQ_STEPS)
#define HDR_SIZE 16u
#define GLOB_SIZE (2u * G_COUNT + 2u + 4u)

typedef struct {
    uint8_t *b;
    size_t n, cap;
} wr_t;
static void w8(wr_t *w, uint32_t v) { if (w->n < w->cap) w->b[w->n] = (uint8_t)v; w->n++; }
static void w16(wr_t *w, uint32_t v) { w8(w, v); w8(w, v >> 8); }
static void w32(wr_t *w, uint32_t v) { w16(w, v); w16(w, v >> 16); }
static uint32_t r8(const uint8_t *b, size_t *o) { return b[(*o)++]; }
static uint32_t r16(const uint8_t *b, size_t *o) { uint32_t v = r8(b, o); return v | r8(b, o) << 8; }
static uint32_t r32(const uint8_t *b, size_t *o) { uint32_t v = r16(b, o); return v | r16(b, o) << 16; }

static void hdr_put(wr_t *w, uint32_t magic, uint32_t strips)
{
    w32(w, magic);
    w16(w, ST_VERSION);
    w16(w, P_COUNT);
    w16(w, G_COUNT);
    w16(w, strips);
    w16(w, MSEQ_LANES * MSEQ_STEPS);
    w16(w, 0);
}
static void rec_put(wr_t *w, int s)
{
    const track_t *t = &trk[s];
    uint32_t i, k;
    w8(w, t->eng_req % NENGINES);
    w8(w, t->preset);
    w8(w, (uint32_t)(uint8_t)cl_ch[s]);
    w8(w, (uint32_t)(uint8_t)cl_oct[s]);
    for (i = 0; i < P_COUNT; i++)
        w16(w, (uint16_t)t->p[i]);
    for (i = 0; i < MSEQ_LANES; i++)
        for (k = 0; k < MSEQ_STEPS; k++)
            w8(w, (uint8_t)t->ms[i][k]);
}
/* a record into strip s (ctl_lock held): the sound as the panel would load it, then its own values, clamped */
static void rec_get(int s, const uint8_t *b, int keep_routing)
{
    track_t *t = &trk[s];
    size_t o = 0;
    uint32_t e = r8(b, &o) % NENGINES, pr = r8(b, &o), i, k;
    int32_t ch = (int8_t)r8(b, &o), oc = (int8_t)r8(b, &o), mute = t->p[P_MUTE];
    int16_t p[P_COUNT];
    int8_t ms[MSEQ_LANES][MSEQ_STEPS];
    for (i = 0; i < P_COUNT; i++)
        p[i] = (int16_t)r16(b, &o);
    for (i = 0; i < MSEQ_LANES; i++)
        for (k = 0; k < MSEQ_STEPS; k++)
            ms[i][k] = (int8_t)clamp((int8_t)r8(b, &o), -8, 7);
    fm1_irq_off();
    if (e != t->eng_req)
        set_engine_of(t, e);
    apply_preset_to(t, pr < ENGINES[e]->npresets ? pr : 0u);
    for (i = 0; i < P_COUNT; i++) {
        const param_desc_t *d = i >= P_E0 ? &ENGINES[e]->edit[i - P_E0] : &TP[i];
        if (i == P_ED_FX || (i >= P_SLEN && i <= P_SGATE) || i == P_ROOT || i == P_SCALE || i == P_QUANT ||
            i == P_TRANS || i == P_CHORD || i == P_STRUM || i == P_VLEAD)
            t->p[i] = (int16_t)clamp(p[i], -128, 127);   /* (no page: kept as stored, bounded) */
        else
            t->p[i] = (int16_t)clamp(p[i], d->min, d->max);
    }
    t->p[P_LYMODE] = LY_OFF;
    memcpy(t->ms, ms, sizeof t->ms);
    if (keep_routing)
        t->p[P_MUTE] = (int16_t)mute;
    fm1_irq_on();
    fm6_track_loaded(t);                           /* (the stored PTCH) */
    if (!keep_routing) {
        pthread_mutex_lock(&midi_lock);
        strip_release((uint32_t)s);
        cl_ch[s] = (int8_t)clamp(ch, 0, CL_KEYS);
        cl_oct[s] = (int8_t)clamp(oc, -3, 3);
        pthread_mutex_unlock(&midi_lock);
    }
    bump(s);
}
static int hdr_ok(const uint8_t *b, size_t len, uint32_t magic, uint32_t strips, size_t size)
{
    size_t o = 0;
    if (len != size || len < HDR_SIZE)
        return 0;
    return r32(b, &o) == magic && r16(b, &o) == ST_VERSION && r16(b, &o) == P_COUNT && r16(b, &o) == G_COUNT &&
           r16(b, &o) == strips && r16(b, &o) == MSEQ_LANES * MSEQ_STEPS;
}

size_t cl_state_size(void) { return HDR_SIZE + NPART * REC_SIZE + GLOB_SIZE; }
size_t cl_state_save(uint8_t *buf, size_t cap)
{
    wr_t w = {buf, 0, cap};
    uint32_t i;
    if (!cl_ready || !buf || cap < cl_state_size())
        return 0;
    pthread_mutex_lock(&ctl_lock);
    hdr_put(&w, ST_MAGIC, NPART);
    for (i = 0; i < NPART; i++)
        rec_put(&w, (int)i);
    for (i = 0; i < G_COUNT; i++)
        w16(&w, (uint16_t)song.g[i]);
    w16(&w, song.master_q12);
    w8(&w, tune_cfg.sys);
    w8(&w, tune_cfg.root);
    w8(&w, (uint8_t)tune_cfg.a4);
    w8(&w, midi_bend);
    pthread_mutex_unlock(&ctl_lock);
    return w.n;
}
int cl_state_load(const uint8_t *b, size_t len)
{
    size_t o = HDR_SIZE + NPART * REC_SIZE;
    uint32_t i;
    if (!cl_ready || !b || !hdr_ok(b, len, ST_MAGIC, NPART, cl_state_size()))
        return -1;
    pthread_mutex_lock(&ctl_lock);
    for (i = 0; i < NPART; i++)
        rec_get((int)i, b + HDR_SIZE + i * REC_SIZE, 0);
    for (i = 0; i < G_COUNT; i++) {
        int32_t v = (int16_t)r16(b, &o);
        song.g[i] = (int16_t)clamp(v, GP[i].min, GP[i].max > GP[i].min ? GP[i].max : 32767);
    }
    song.g[G_SYNC] = (int16_t)(song.g[G_SYNC] ? 1 : 0);
    song.master_q12 = (uint32_t)clamp((int32_t)r16(b, &o), 0, 4096);
    tune_cfg.sys = (uint8_t)clamp((int32_t)r8(b, &o), 0, TU_USER - 1);
    tune_cfg.root = (uint8_t)clamp((int32_t)r8(b, &o), 0, 11);
    tune_cfg.a4 = (int8_t)clamp((int8_t)r8(b, &o), -40, 40);
    midi_bend = (uint8_t)clamp((int32_t)r8(b, &o), 0, 24);
    tune_build();
    atomic_fetch_add(&cl_mchg, 1u);
    pthread_mutex_unlock(&ctl_lock);
    return 0;
}

size_t cl_strip_patch_size(void) { return HDR_SIZE + REC_SIZE; }
size_t cl_strip_patch_save(int s, uint8_t *buf, size_t cap)
{
    wr_t w = {buf, 0, cap};
    if (!cl_ready || !strip_ok(s) || !buf || cap < cl_strip_patch_size())
        return 0;
    pthread_mutex_lock(&ctl_lock);
    hdr_put(&w, PP_MAGIC, 1);
    rec_put(&w, s);
    pthread_mutex_unlock(&ctl_lock);
    return w.n;
}
int cl_strip_patch_load(int s, const uint8_t *b, size_t len)
{
    if (!cl_ready || !strip_ok(s) || !b || !hdr_ok(b, len, PP_MAGIC, 1, cl_strip_patch_size()))
        return -1;
    pthread_mutex_lock(&ctl_lock);
    rec_get(s, b + HDR_SIZE, 1);
    pthread_mutex_unlock(&ctl_lock);
    return 0;
}

#include "clipper_slots.c"                       /* the user slots, from WAV files */
