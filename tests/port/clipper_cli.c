/* SPDX-License-Identifier: GPL-3.0-only */
/* The desktop test tool of the Android port's core (firmware/port/clipper_core.h): it uses the public interface
 * only, so it tests what the app gets.
 *   clipper_cli check [DIR]        every engine and sound, routing, octave, parameters, CCs, program change, the
 *                                  arpeggiator on every strip, WAVE on two strips, state, patches, load; WAVs in DIR
 *   clipper_cli threads [SECS]     a real-time audio thread, MIDI and control from others; then the audio stalls
 *   clipper_cli midi IN.mid OUT.wav  a standard MIDI file through the strips (channels 1..4)
 *   clipper_cli impact [-v]        how much BRITE and TIMBR change each factory sound (firmware/port/macro_impact.h) */
#include <math.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <sys/wait.h>
#include <unistd.h>
#include "clipper_core.h"

static int fails;
static void check(int ok, const char *fmt, ...) __attribute__((format(printf, 2, 3)));
#include <stdarg.h>
static void check(int ok, const char *fmt, ...)
{
    va_list a;
    char b[256];
    va_start(a, fmt);
    vsnprintf(b, sizeof b, fmt, a);
    va_end(a);
    printf("port: %-96s %s\n", b, ok ? "ok" : "FAIL");
    fails += !ok;
}

/* ------------------------------------------------------------------ WAV */
typedef struct {
    FILE *f;
    uint32_t frames;
} wav_t;
static void wav_u32(FILE *f, uint32_t v) { fwrite(&v, 4, 1, f); }
static void wav_u16(FILE *f, uint16_t v) { fwrite(&v, 2, 1, f); }
static int wav_open(wav_t *w, const char *path)
{
    w->frames = 0;
    w->f = path ? fopen(path, "wb") : 0;
    if (!w->f)
        return path ? -1 : 0;
    fwrite("RIFF\0\0\0\0WAVEfmt ", 1, 16, w->f);
    wav_u32(w->f, 16);
    wav_u16(w->f, 1);
    wav_u16(w->f, 2);
    wav_u32(w->f, CL_RATE);
    wav_u32(w->f, CL_RATE * 4u);
    wav_u16(w->f, 4);
    wav_u16(w->f, 16);
    fwrite("data\0\0\0\0", 1, 8, w->f);
    return 0;
}
static void wav_put(wav_t *w, const float *x, uint32_t frames)
{
    uint32_t i;
    if (!w->f)
        return;
    for (i = 0; i < 2u * frames; i++) {
        float v = x[i] * 32767.0f;
        int16_t s = (int16_t)(v > 32767.0f ? 32767 : v < -32768.0f ? -32768 : v);
        fwrite(&s, 2, 1, w->f);
    }
    w->frames += frames;
}
static void wav_close(wav_t *w)
{
    if (!w->f)
        return;
    fseek(w->f, 4, SEEK_SET);
    wav_u32(w->f, 36u + w->frames * 4u);
    fseek(w->f, 40, SEEK_SET);
    wav_u32(w->f, w->frames * 4u);
    fclose(w->f);
    w->f = 0;
}

/* ------------------------------------------------------------------ rendering */
typedef struct {
    double peak, sum2;
    uint32_t n, bad, over, zc;
    float last;
} stats_t;
static float buf[2 * 4096];
static wav_t cur_wav;
/* render SECS seconds in callbacks of 192 frames (as Oboe), cl_tick every ~10 ms; stats of the left+right mix */
static void render(double secs, stats_t *st)
{
    uint32_t total = (uint32_t)(secs * CL_RATE), done = 0, since_tick = 0;
    while (done < total) {
        uint32_t n = total - done < 192u ? total - done : 192u, i;
        cl_render(buf, n);
        for (i = 0; i < n; i++) {
            float l = buf[2 * i], r = buf[2 * i + 1], m = 0.5f * (l + r);
            if (!isfinite(l) || !isfinite(r)) {
                if (st)
                    st->bad++;
                continue;
            }
            if (st) {
                double a = fabs(l) > fabs(r) ? fabs(l) : fabs(r);
                if (a > st->peak)
                    st->peak = a;
                if (a > 1.0)
                    st->over++;
                st->sum2 += (double)m * m;
                st->n++;
                if ((st->last < 0.0f && m >= 0.0f))
                    st->zc++;
                st->last = m;
            }
        }
        wav_put(&cur_wav, buf, n);
        done += n;
        if ((since_tick += n) >= 441u) {
            since_tick = 0;
            cl_tick();
        }
    }
}

static void midi3(uint32_t a, uint32_t b, uint32_t c)
{
    uint8_t m[3] = {(uint8_t)a, (uint8_t)b, (uint8_t)c};
    cl_midi(m, 3);
}
static void midi2(uint32_t a, uint32_t b)
{
    uint8_t m[2] = {(uint8_t)a, (uint8_t)b};
    cl_midi(m, 2);
}
static void midi1(uint32_t a)
{
    uint8_t m = (uint8_t)a;
    cl_midi(&m, 1);
}
static void quiet(void)                            /* everything released and rung out */
{
    cl_all_notes_off();
    render(1.5, 0);
    { int s; for (s = 0; s < CL_STRIPS; s++) cl_meter(s); }
}
static int P(const char *k)
{
    int i = cl_param_find(k);
    if (i < 0) {
        fprintf(stderr, "no parameter %s\n", k);
        exit(2);
    }
    return i;
}
static int M(const char *k)
{
    int i = cl_master_find(k);
    if (i < 0) {
        fprintf(stderr, "no master value %s\n", k);
        exit(2);
    }
    return i;
}
static void solo_strip(int s)                      /* only strip s listens (channel s + 1); the others off */
{
    int k;
    for (k = 0; k < CL_STRIPS; k++)
        cl_set_channel(k, k == s ? s + 1 : 0);
}
static void routing_default(void)
{
    int k;
    for (k = 0; k < CL_STRIPS; k++) {
        cl_set_channel(k, k + 1);
        cl_set_octave(k, 0);
    }
}

/* ------------------------------------------------------------------ check */
static void check_sounds(const char *dir)
{
    int e, p, silent_total = 0, sounds = 0;
    char path[512];
    solo_strip(0);
    for (e = 0; e < cl_engines(); e++) {
        int np = cl_presets(e), quiet_n = 0, bad = 0, over = 0;
        double worst = 0.0;
        char quiet_names[512] = "";
        if (dir) {
            snprintf(path, sizeof path, "%s/engine_%02d_%s.wav", dir, e, cl_engine_name(e));
            wav_open(&cur_wav, path);
        }
        for (p = 0; p < np; p++) {
            stats_t st = {0};
            cl_set_sound(0, e, p);
            midi3(0x90, 48, 100);
            midi3(0x90, 55, 100);
            midi3(0x90, 64, 90);
            render(0.6, &st);
            midi3(0x80, 48, 0);
            midi3(0x80, 55, 0);
            midi3(0x80, 64, 0);
            render(0.25, &st);
            sounds++;
            bad += st.bad;
            over += st.over;
            if (st.peak > worst)
                worst = st.peak;
            if (st.peak < 0.003) {
                quiet_n++;
                if (strlen(quiet_names) < 400) {
                    strcat(quiet_names, " ");
                    strcat(quiet_names, cl_preset_name(e, p));
                }
            }
            cl_all_notes_off();
            render(0.05, 0);
        }
        wav_close(&cur_wav);
        silent_total += quiet_n;
        check(bad == 0 && over == 0 && np > 0 && quiet_n * 4 <= np,
              "%-8s %3d sounds: finite, within full scale (peak %.2f), %d near silent%s%s", cl_engine_name(e), np, worst,
              quiet_n, quiet_n ? ":" : "", quiet_names);
        quiet();
    }
    check(sounds >= 400, "every factory sound played: %d", sounds);
    (void)silent_total;
}

static void check_routing(void)
{
    int s, k;
    quiet();
    routing_default();
    for (s = 0; s < CL_STRIPS; s++)
        cl_set_sound(s, 0, 0);                    /* ANALOG's first: a steady sound */
    render(0.1, 0);
    for (s = 0; s < CL_STRIPS; s++) {
        int32_t m[CL_STRIPS];
        int ok = 1;
        for (k = 0; k < CL_STRIPS; k++)
            cl_meter(k);
        midi3(0x90 | (uint32_t)s, 60, 100);
        render(0.3, 0);
        for (k = 0; k < CL_STRIPS; k++)
            m[k] = cl_meter(k);
        for (k = 0; k < CL_STRIPS; k++)
            ok &= k == s ? m[k] > 300 : m[k] < 30;
        check(ok, "MIDI channel %d plays strip %d alone (meters %d %d %d %d)", s + 1, s + 1, m[0], m[1], m[2], m[3]);
        midi3(0x80 | (uint32_t)s, 60, 0);
        quiet();
    }
    /* two strips on one channel: both play */
    cl_set_channel(2, 1);
    for (k = 0; k < CL_STRIPS; k++)
        cl_meter(k);
    midi3(0x90, 60, 100);
    render(0.3, 0);
    {
        int32_t a = cl_meter(0), b = cl_meter(2), c = cl_meter(1);
        check(a > 300 && b > 300 && c < 30, "two strips on channel 1 both play (strips 1 and 3: %d %d; strip 2: %d)", a, b, c);
    }
    midi3(0x80, 60, 0);
    quiet();
    /* a strip off (channel 0) hears nothing */
    cl_set_channel(2, 0);
    midi3(0x92, 60, 100);
    render(0.3, 0);
    check(cl_meter(2) < 30, "a strip with its channel off is silent");
    midi3(0x82, 60, 0);
    routing_default();
    quiet();
    /* the screen's keyboard: it plays the chosen strip alone (2 and 4 on KEYS, 2 chosen), MIDI does not reach them,
       others do not hear it */
    {
        uint32_t act = cl_midi_activity(16);
        int hold = P("ARP_HOLD"), rel = P("REL"), rel1 = cl_get(1, rel), rel3 = cl_get(3, rel);
        cl_set_channel(1, CL_KEYS);
        cl_set_channel(3, CL_KEYS);
        for (k = 0; k < CL_STRIPS; k++)
            cl_meter(k);
        cl_keys(1, 60, 100);
        render(0.3, 0);
        {
            int32_t a = cl_meter(0), b = cl_meter(1), c = cl_meter(2), d = cl_meter(3);
            check(a < 30 && b > 300 && c < 30 && d < 30 && cl_channel(1) == CL_KEYS && cl_midi_activity(16) == act + 1u,
                  "the keys play the chosen strip on KEYS (2: %d), not the other on KEYS (4: %d) nor 1, 3 (%d %d)",
                  b, d, a, c);
        }
        cl_keys(1, 60, 0);
        quiet();
        /* a strip chosen that is not on KEYS: nothing plays */
        cl_keys(2, 60, 100);
        cl_keys(0, 62, 100);
        render(0.3, 0);
        {
            int32_t a = cl_meter(0), b = cl_meter(1), c = cl_meter(2), d = cl_meter(3);
            check(a < 30 && b < 30 && c < 30 && d < 30, "the keys with a strip chosen that is not on KEYS: silence (%d %d %d %d)",
                  a, b, c, d);
        }
        cl_keys(2, 60, 0);
        cl_keys(0, 62, 0);
        /* a key pressed on strip 2, let go after strip 4 is chosen: it does not stick; 4's own note goes on */
        cl_set(1, rel, 0);
        cl_set(3, rel, 0);
        cl_keys(1, 62, 100);
        render(0.2, 0);
        cl_keys(3, 64, 100);                      /* (4 chosen, a key played on it) */
        render(0.2, 0);
        {
            int v2 = cl_voices(1), v4 = cl_voices(3);
            cl_keys(3, 62, 0);                    /* (2's key let go, 4 chosen) */
            render(1.5, 0);
            check(v2 > 0 && v4 > 0 && cl_voices(1) == 0 && cl_voices(3) > 0,
                  "a key let go after another strip is chosen does not stick (strip 2: %d voices, then %d; strip 4 "
                  "plays on: %d)", v2, cl_voices(1), cl_voices(3));
        }
        cl_keys(3, 64, 0);
        quiet();
        /* held notes on one strip (HOLD, the keyboard hold) keep sounding while another strip is played and let go */
        cl_set(1, hold, 1);
        cl_keys(1, 60, 100);
        render(0.1, 0);
        cl_keys(1, 60, 0);                        /* (let go: HOLD keeps it) */
        cl_keys(3, 67, 100);                      /* (4 chosen and played) */
        render(0.3, 0);
        cl_keys(3, 67, 0);
        render(1.5, 0);
        cl_meter(1);
        render(0.2, 0);
        {
            int32_t b = cl_meter(1);
            check(cl_voices(1) > 0 && b > 300 && cl_voices(3) == 0,
                  "HOLD on strip 2: its note sounds on while strip 4 is played and let go (%d voices, %d; strip 4: %d)",
                  cl_voices(1), b, cl_voices(3));
        }
        cl_set(1, hold, 0);
        cl_set(1, rel, rel1);
        cl_set(3, rel, rel3);
        quiet();
        cl_set_channel(3, 4);
        render(0.5, 0);
        for (k = 0; k < CL_STRIPS; k++)
            cl_meter(k);
        midi3(0x91, 60, 100);
        render(0.3, 0);
        check(cl_meter(1) < 30, "a strip on KEYS does not answer MIDI on its old channel (%d)", cl_meter(1));
        midi3(0x81, 60, 0);
        cl_set_channel(1, 99);
        check(cl_channel(1) == CL_KEYS, "a channel past KEYS is KEYS");
        /* the SOUND page's keyboard: one strip, its channel off */
        cl_set_channel(2, 0);
        for (k = 0; k < CL_STRIPS; k++)
            cl_meter(k);
        cl_play(2, 60, 100);
        render(0.3, 0);
        {
            int32_t a = cl_meter(0), b = cl_meter(1), c = cl_meter(2), d = cl_meter(3);
            check(c > 300 && a < 30 && b < 30 && d < 30, "a note played on strip 3 alone, its channel off (%d; others %d %d %d)",
                  c, a, b, d);
        }
        cl_play(2, 60, 0);
        routing_default();
        quiet();
    }
}

static double pitch_of(int strip, int oct)         /* zero crossings a second of a held note */
{
    stats_t st = {0};
    cl_set_octave(strip, oct);
    midi3(0x90 | (uint32_t)strip, 57, 100);
    render(0.3, 0);
    render(1.0, &st);
    midi3(0x80 | (uint32_t)strip, 57, 0);
    quiet();
    return st.zc;
}
static void check_octave(void)
{
    double a, b, c;
    int e = -1, k;
    for (k = 0; k < cl_engines(); k++)
        if (!strcmp(cl_engine_name(k), "WHEEL"))
            e = k;
    solo_strip(1);
    cl_set_sound(1, e < 0 ? 0 : e, 0);
    cl_strip_reset(1);                            /* (the sound as it loads, not what earlier tests left) */
    a = pitch_of(1, 0);
    b = pitch_of(1, 1);
    c = pitch_of(1, -1);
    check(b > a * 1.8 && b < a * 2.2 && c > a * 0.45 && c < a * 0.55,
          "octave +1 / -1 on a strip: %.0f / %.0f / %.0f crossings a second", c, a, b);
    /* a note held across an octave change ends on its note-off */
    cl_set_octave(1, 0);
    midi3(0x91, 60, 100);
    render(0.2, 0);
    cl_set_octave(1, 2);
    midi3(0x81, 60, 0);
    render(1.5, 0);
    check(cl_voices(1) == 0, "a note held across an octave change is released by its note-off");
    cl_set_octave(1, 0);
    routing_default();
}

static int32_t cl_param_info_min(int i) { cl_param_info_t in; cl_param_info(0, i, &in); return in.min; }
static void check_params(void)
{
    int i, n = cl_param_count(), ok = 1, okt = 1;
    cl_set_sound(0, 0, 0);
    for (i = 0; i < n; i++) {
        cl_param_info_t in;
        int32_t keep = cl_get(0, i);
        cl_param_info(0, i, &in);
        if (in.min > in.max || keep < in.min || keep > in.max) {
            printf("port:   %s: range %d..%d, value %d\n", cl_param_key(i), in.min, in.max, keep);
            ok = 0;
        }
        cl_set(0, i, in.max + 1000);
        ok &= cl_get(0, i) == in.max;
        cl_set(0, i, in.min - 1000);
        ok &= cl_get(0, i) == in.min;
        okt &= cl_param_text(0, i, in.def)[0] != 0 && cl_param_label(0, i)[0] != 0;
        cl_set(0, i, keep);
        ok &= cl_get(0, i) == keep;
    }
    check(ok, "%d strip parameters: within their ranges, clamped, read back", n);
    check(okt, "every strip parameter has a label and a value text");
    ok = 1;
    for (i = 0; i < cl_master_count(); i++) {
        cl_param_info_t in;
        int32_t keep = cl_master_get(i);
        cl_master_info(i, &in);
        cl_master_set(i, in.max + 1000);
        ok &= cl_master_get(i) == in.max;
        cl_master_set(i, in.min - 1000);
        ok &= cl_master_get(i) == in.min;
        ok &= cl_master_text(i, in.def)[0] != 0;
        cl_master_set(i, keep);
        ok &= cl_master_get(i) == keep;
    }
    check(ok, "%d master values: clamped, read back, texts", cl_master_count());
    {   /* every named value of every engine, as the app reads them all for its menus (a list that starts above 0,
         * SAMPLE's SET, GRAIN's SRC, FMODEL: its names from the minimum) */
        int e, bad = 0, named = 0;
        char first[32];
        for (e = 0; e < cl_engines(); e++) {
            cl_set_engine(0, e);
            for (i = 0; i < n; i++) {
                cl_param_info_t in;
                int32_t v;
                cl_param_info(0, i, &in);
                if (!in.enumerated || in.max - in.min > 63)
                    continue;
                for (v = in.min; v <= in.max; v++, named++)
                    bad += cl_param_text(0, i, v)[0] == 0;
            }
        }
        snprintf(first, sizeof first, "%s", cl_param_text(0, P("FMODEL"), cl_param_info_min(P("FMODEL"))));
        cl_set_sound(0, 0, 0);
        check(!bad && !strcmp(first, "SVF"), "%d named values of every engine have their names (%d empty; FMODEL's first: %s)",
              named, bad, first);
    }
    {
        int e0 = P("E0");
        char l0[32], l1[32];
        cl_set_sound(0, 0, 0);
        snprintf(l0, sizeof l0, "%s", cl_param_label(0, e0));
        cl_set_sound(0, 1, 0);
        snprintf(l1, sizeof l1, "%s", cl_param_label(0, e0));
        check(strcmp(l0, l1) != 0, "the engine's own values carry its names (%s: %s, %s: %s)", cl_engine_name(0), l0,
              cl_engine_name(1), l1);
    }
}

static void check_cc(void)
{
    uint32_t c0;
    int lv = P("LEVEL"), m1 = P("MAC1"), m4 = P("MAC4");
    cl_set_sound(0, 0, 0);
    c0 = cl_changes(0);
    midi3(0xB0, 7, 0);
    midi3(0xB0, 16, 0);
    midi3(0xB0, 19, 127);
    render(0.02, 0);
    check(cl_get(0, lv) == 0 && cl_get(0, m1) == -64 && cl_get(0, m4) == 127,
          "CC 7 / 16 / 19 on channel 1 set strip 1's LEVEL, BRITE, SPACE (%d %d %d)", cl_get(0, lv), cl_get(0, m1),
          cl_get(0, m4));
    check(cl_changes(0) != c0, "a CC moves the strip's change counter");
    check(cl_get(1, lv) != 0, "... and not strip 2's");
    check(cl_param_cc(lv) == 7 && cl_param_cc(m1) == 16, "the CC map: LEVEL 7, BRITE 16");
    cl_set(0, lv, 104);
    cl_set(0, m1, 0);
    cl_set(0, m4, 0);
}

static void check_program_change(void)
{
    int i, want = -1;
    for (i = 0; i < cl_bank_size(); i++)
        if (i == 5)
            want = i;
    midi3(0xB1, 0, 0);
    midi2(0xC1, 5);
    render(0.02, 0);
    check(cl_engine(1) == cl_bank_engine(want) && cl_preset(1) == cl_bank_preset(want),
          "program change 6 on channel 2: strip 2 plays the 6th sound of the list (%s %s)",
          cl_engine_name(cl_bank_engine(want)), cl_preset_name(cl_bank_engine(want), cl_bank_preset(want)));
    check(cl_bank_size() >= 400, "the sound list by kind holds %d sounds (first %s, last %s)", cl_bank_size(),
          cl_bank_kind(0), cl_bank_kind(cl_bank_size() - 1));
}

static int onsets(int strip, double secs)          /* voices starting, in 5 ms steps */
{
    int n = 0, last = cl_voices(strip);
    double t;
    for (t = 0; t < secs; t += 0.005) {
        int v;
        render(0.005, 0);
        v = cl_voices(strip);
        n += v > last;
        last = v;
    }
    return n;
}
static void check_arp(void)
{
    int s, mode = P("ARP_MODE");
    quiet();
    routing_default();
    cl_master_set(M("SYNC"), 0);
    cl_master_set(M("TEMPO"), 120);
    for (s = 0; s < CL_STRIPS; s++) {
        int a, b;
        cl_set_sound(s, 0, 0);
        cl_set(s, P("REL"), 0);
        cl_set(s, mode, 0);
        midi3(0x90 | (uint32_t)s, 60, 100);
        midi3(0x90 | (uint32_t)s, 64, 100);
        midi3(0x90 | (uint32_t)s, 67, 100);
        a = onsets(s, 1.0);
        midi3(0x80 | (uint32_t)s, 60, 0);
        midi3(0x80 | (uint32_t)s, 64, 0);
        midi3(0x80 | (uint32_t)s, 67, 0);
        quiet();
        cl_set(s, mode, 1);                       /* UP */
        midi3(0x90 | (uint32_t)s, 60, 100);
        midi3(0x90 | (uint32_t)s, 64, 100);
        midi3(0x90 | (uint32_t)s, 67, 100);
        b = onsets(s, 1.0);
        midi3(0x80 | (uint32_t)s, 60, 0);
        midi3(0x80 | (uint32_t)s, 64, 0);
        midi3(0x80 | (uint32_t)s, 67, 0);
        render(0.5, 0);
        check(a <= 3 && b >= 6, "strip %d: the arpeggiator runs (chord held: %d note starts in 1 s, ARP UP: %d)", s + 1, a, b);
        cl_set(s, mode, 0);
        quiet();
    }
    /* the MIDI clock: START and 24 pulses a beat at 150 BPM */
    {
        int i, tempo = M("TEMPO");
        cl_master_set(M("SYNC"), 1);
        midi1(0xFA);
        for (i = 0; i < 24 * 8; i++) {
            midi1(0xF8);
            render(60.0 / 150.0 / 24.0, 0);
        }
        check(abs(cl_master_get(tempo) - 150) <= 2, "MIDI clock at 150 BPM: the tempo follows (%d)", cl_master_get(tempo));
        midi1(0xFC);
        render(0.1, 0);
        cl_master_set(M("SYNC"), 0);
        cl_master_set(tempo, 120);
    }
}

static void check_wave_strips(void)
{
    int e = -1, k, s;
    int32_t m[2];
    for (k = 0; k < cl_engines(); k++)
        if (!strcmp(cl_engine_name(k), "WAVE"))
            e = k;
    quiet();
    routing_default();
    cl_set_sound(0, e, 0);
    cl_set_sound(1, e, 0);
    cl_set(0, P("E0"), 0);
    cl_set(1, P("E0"), 7);
    render(0.1, 0);
    for (s = 0; s < 2; s++)
        cl_meter(s);
    midi3(0x90, 60, 100);
    midi3(0x91, 64, 100);
    render(0.5, 0);
    m[0] = cl_meter(0);
    m[1] = cl_meter(1);
    {
        char t0[32], t1[32];
        snprintf(t0, sizeof t0, "%s", cl_param_text(0, P("E0"), cl_get(0, P("E0"))));
        snprintf(t1, sizeof t1, "%s", cl_param_text(1, P("E0"), cl_get(1, P("E0"))));
        check(m[0] > 300 && m[1] > 300 && strcmp(t0, t1), "WAVE on two strips with two tables (%s, %s): both sound (%d %d)",
              t0, t1, m[0], m[1]);
    }
    quiet();
}

static void scramble(void)
{
    int s;
    for (s = 0; s < CL_STRIPS; s++) {
        cl_set_sound(s, (s * 5 + 3) % cl_engines(), 1);
        cl_set(s, P("MAC2"), 20 - s);
        cl_set(s, P("M3_SRC"), 2);
        cl_set_channel(s, 16 - s);
        cl_set_octave(s, s - 2);
    }
    cl_master_set(M("REV_TYPE"), 2);
    cl_master_set(M("TUNE_A4"), -8);
    cl_master_set(M("VOLUME"), 1000);
}
static void check_state(void)
{
    size_t n = cl_state_size(), m;
    uint8_t *a = malloc(n), *b = malloc(n), *c = malloc(n);
    int s;
    for (s = 0; s < CL_STRIPS; s++) {
        cl_set_sound(s, (s * 7 + 2) % cl_engines(), 2);
        cl_set(s, P("LEVEL"), 90 + s);
        cl_set(s, P("M1_SRC"), 1);
        cl_set(s, P("M1_DST"), 2);
        cl_set(s, P("M1_AMT"), -10 * s);
        cl_set(s, P("ARP_MODE"), s);
    }
    cl_set_octave(3, 2);
    cl_master_set(M("DLY_MODE"), 1);
    cl_master_set(M("TUNE_SYS"), 3);
    m = cl_state_save(a, n);
    check(m == n && n > 1000, "state saved (%zu bytes)", m);
    scramble();
    check(cl_state_load(a, n) == 0, "state loaded");
    cl_state_save(b, n);
    check(!memcmp(a, b, n), "save, scramble, load: the same state, byte for byte");
    memcpy(c, a, n);
    c[0] ^= 0xFF;
    scramble();
    cl_state_save(b, n);
    check(cl_state_load(c, n) < 0 && cl_state_load(a, n - 1) < 0 && cl_state_load(a, 3) < 0,
          "a broken blob is refused (magic, size)");
    cl_state_save(c, n);
    check(!memcmp(b, c, n), "... and changes nothing");
    memcpy(c, a, n);
    memset(c + 16 + 4, 0x7F, 40);                 /* out-of-range values in strip 1: clamped */
    check(cl_state_load(c, n) == 0 && cl_get(0, P("LEVEL")) <= 127, "out-of-range values load clamped");
    cl_state_load(a, n);
    /* a strip patch onto another strip: the sound comes, the channel stays */
    {
        size_t pn = cl_strip_patch_size();
        uint8_t *pp = malloc(pn);
        int ch2 = cl_channel(2);
        check(cl_strip_patch_save(0, pp, pn) == pn, "strip patch saved (%zu bytes)", pn);
        check(cl_strip_patch_load(2, pp, pn) == 0 && cl_engine(2) == cl_engine(0) && cl_preset(2) == cl_preset(0) &&
                  cl_get(2, P("M1_AMT")) == cl_get(0, P("M1_AMT")) && cl_channel(2) == ch2,
              "strip 1's patch onto strip 3: its sound and values, strip 3's channel kept");
        pp[1] ^= 1;
        check(cl_strip_patch_load(2, pp, pn) < 0, "a broken patch is refused");
        free(pp);
    }
    free(a);
    free(b);
    free(c);
    routing_default();
}

/* INITIALIZE (cl_reset): everything as cl_init left it, notes let go; RESET of the engine's values (cl_engine_reset) */
static uint8_t *initial_state;
static void check_reset(void)
{
    size_t n = cl_state_size();
    uint8_t *b = malloc(n);
    int s, e0 = P("E0"), k, same = 1, kept;
    int16_t v[8];
    cl_set_sound(0, 12, 3);                       /* HYBRID, its fourth sound */
    for (k = 0; k < 8; k++)
        v[k] = (int16_t)cl_get(0, e0 + k);
    cl_set(0, P("LEVEL"), 77);
    for (k = 0; k < 8; k++)
        cl_set(0, e0 + k, k & 1 ? -20 : 5);
    cl_engine_reset(0);
    for (k = 0; k < 8; k++)
        same &= cl_get(0, e0 + k) == v[k];
    kept = cl_get(0, P("LEVEL")) == 77 && cl_engine(0) == 12 && cl_preset(0) == 3;
    check(same && kept, "RESET: the engine's eight values back to the sound's own, the rest kept");
    for (s = 0; s < CL_STRIPS; s++) {             /* a setup far from the start, notes held */
        cl_set_sound(s, (s * 5 + 3) % cl_engines(), 1);
        cl_set(s, P("ARP_MODE"), 2);
        cl_set_channel(s, 9 + s);
        cl_set_octave(s, -1);
        midi3(0x90 | (uint32_t)(8 + s), 60, 100);
    }
    cl_master_set(M("TEMPO"), 177);
    cl_master_set(M("REV_TYPE"), 3);
    render(0.3, 0);
    cl_reset();
    render(2.0, 0);
    cl_state_save(b, n);
    {
        int sounding = 0;
        for (s = 0; s < CL_STRIPS; s++)
            sounding += cl_voices(s);
        check(!memcmp(b, initial_state, n) && sounding == 0 && cl_channel(3) == 4,
              "INITIALIZE: the state as at the start, byte for byte, channels 1-4, every note let go (%d sounding)",
              sounding);
    }
    free(b);
    routing_default();
}

/* ------------------------------------------------------------------ user slots */
/* a WAV in memory: 16-bit, nch channels, the given samples (the same on every channel) */
static uint8_t *wav_mem(const float *x, uint32_t n, uint32_t rate, uint32_t nch, size_t *len)
{
    uint32_t data = n * nch * 2u, i, c;
    uint8_t *b = malloc(44u + data), *p = b;
    #define W32(v) do { uint32_t _v = (v); p[0] = (uint8_t)_v; p[1] = (uint8_t)(_v >> 8); p[2] = (uint8_t)(_v >> 16); p[3] = (uint8_t)(_v >> 24); p += 4; } while (0)
    #define W16(v) do { uint32_t _v = (v); p[0] = (uint8_t)_v; p[1] = (uint8_t)(_v >> 8); p += 2; } while (0)
    memcpy(p, "RIFF", 4), p += 4;
    W32(36u + data);
    memcpy(p, "WAVEfmt ", 8), p += 8;
    W32(16u);
    W16(1u);
    W16(nch);
    W32(rate);
    W32(rate * nch * 2u);
    W16(nch * 2u);
    W16(16u);
    memcpy(p, "data", 4), p += 4;
    W32(data);
    for (i = 0; i < n; i++)
        for (c = 0; c < nch; c++)
            W16((uint32_t)(uint16_t)(int16_t)(x[i] * 20000.0f));
    #undef W32
    #undef W16
    *len = 44u + data;
    return b;
}
static stats_t slot_st;                           /* the last play_meter's output */
static int32_t play_meter(int s, int note)
{
    int32_t m;
    quiet();
    cl_meter(s);
    memset(&slot_st, 0, sizeof slot_st);
    midi3(0x90 | (uint32_t)s, (uint32_t)note, 100);
    render(0.4, &slot_st);
    m = cl_meter(s);
    midi3(0x80 | (uint32_t)s, (uint32_t)note, 0);
    return m;
}
static void check_slots(void)
{
    uint32_t n = 44100, i;
    float *x = malloc(10u * 44100u * sizeof(float));
    uint8_t *w, *img = malloc(cl_slot_size());
    size_t len;
    int r, e0 = P("E0");
    char nm[16];
    routing_default();
    check(cl_slot_kind(0) == CL_SLOT_EMPTY && cl_slot_kind(3) == CL_SLOT_EMPTY, "the user slots start empty");
    /* a sample: one second of A4, stereo, named with its note */
    for (i = 0; i < n; i++)
        x[i] = sinf(2.0f * 3.14159265f * 440.0f * i / 44100.0f) * (i < n - 400u ? 1.0f : (n - i) / 400.0f);
    w = wav_mem(x, n, 44100, 2, &len);
    r = cl_slot_import(0, w, len, "sine_A4.wav", CL_SLOT_SAMPLE, 1);
    free(w);
    snprintf(nm, sizeof nm, "%s", cl_slot_name(0));
    check(r == 0 && cl_slot_kind(0) == CL_SLOT_SAMPLE && !strcmp(nm, "SINE_A4") && cl_slot_seconds_x10(0) == 10 && cl_slot_root(0) == 69 &&
          cl_slot_loop(0), "a WAV into USR1 as a sample (%d, %s, %d.%d s, looped)", r, nm, cl_slot_seconds_x10(0) / 10,
          cl_slot_seconds_x10(0) % 10);
    cl_set_sound(0, 4, 0);                        /* SAMPLE */
    {
        cl_param_info_t in;
        cl_param_info(0, e0, &in);
        snprintf(nm, sizeof nm, "%s", cl_param_text(0, e0, 0));
        check(in.min == 0 && !strcmp(nm, "USR1"), "SAMPLE's SET offers USR1..4 (from %d: %s)", in.min, nm);
    }
    cl_set(0, e0, 0);
    {
        int32_t m = play_meter(0, 69);
        check(m > 300 && slot_st.over == 0 && slot_st.bad == 0, "SAMPLE plays USR1 (meter %d, output peak %.2f, %u over full scale)", m, slot_st.peak, slot_st.over);
    }
    cl_set_sound(0, 8, 0);                        /* GRAIN */
    cl_set(0, e0, 0);
    {
        int32_t m = play_meter(0, 69);
        check(m > 100 && slot_st.over == 0 && slot_st.bad == 0, "GRAIN plays USR1 (meter %d, output peak %.2f, %u over full scale)", m, slot_st.peak, slot_st.over);
    }
    /* too long: shortened to fit, with a fade */
    for (i = 0; i < 10u * 44100u; i++)
        x[i] = sinf(2.0f * 3.14159265f * 220.0f * i / 44100.0f);
    w = wav_mem(x, 10u * 44100u, 44100, 1, &len);
    r = cl_slot_import(2, w, len, "long", CL_SLOT_SAMPLE, 0);
    free(w);
    check(r == 1 && cl_slot_seconds_x10(2) == 73 && !cl_slot_loop(2),
          "a 10 s WAV is shortened to fit a slot (%d: %d.%d s)", r, cl_slot_seconds_x10(2) / 10, cl_slot_seconds_x10(2) % 10);
    /* a wavetable: 4 frames of 2048 points, sine to saw */
    for (i = 0; i < 4u * 2048u; i++) {
        float ph = (float)(i % 2048u) / 2048.0f, f = (float)(i / 2048u) / 3.0f;
        x[i] = (1 - f) * sinf(2.0f * 3.14159265f * ph) + f * (2.0f * ph - 1.0f);
    }
    w = wav_mem(x, 4u * 2048u, 44100, 1, &len);
    r = cl_slot_import(1, w, len, "morph.wav", CL_SLOT_WAVETABLE, 0);
    free(w);
    check(r == 0 && cl_slot_kind(1) == CL_SLOT_WAVETABLE && !strcmp(cl_slot_name(1), "MORPH"),
          "a WAV of single cycles into USR2 as a wavetable (%d)", r);
    cl_set_sound(1, 13, 0);                       /* WAVE, TABL USR2 */
    cl_set(1, e0, 17);
    snprintf(nm, sizeof nm, "%s", cl_param_text(1, e0, 17));
    for (i = 0; i < 20u; i++)
        cl_tick();                                /* (its band-limited table built) */
    {
        int32_t m = play_meter(1, 60);
        check(m > 300 && slot_st.over == 0 && slot_st.bad == 0 && !strcmp(nm, "USR2"), "WAVE plays the table in USR2 (meter %d, output peak %.2f, %u over full scale)", m, slot_st.peak, slot_st.over);
    }
    check(cl_slot_set(0, 57, 0) == 0 && cl_slot_root(0) == 57 && !cl_slot_loop(0) && cl_slot_set(1, 60, 1) == -1 &&
          cl_slot_set(0, 69, 1) == 0 && cl_slot_root(0) == 69 && cl_slot_loop(0),
          "a sample's root and loop changed after the import (a wavetable has neither)");
    /* kept in a file and back */
    {
        size_t got = cl_slot_save(0, img, cl_slot_size());
        cl_slot_clear(0);
        r = cl_slot_kind(0);
        check(got == cl_slot_size() && r == CL_SLOT_EMPTY && cl_slot_load(0, img, got) == 0 &&
              cl_slot_kind(0) == CL_SLOT_SAMPLE && !strcmp(cl_slot_name(0), "SINE_A4") && cl_slot_save(3, img, cl_slot_size()) == 0,
              "a slot saved, cleared, loaded back; an empty slot saves nothing");
    }
    /* what is refused */
    {
        static const uint8_t junk[64] = "RIFF....WAVEnope";
        int r1 = cl_slot_import(3, junk, sizeof junk, "x", CL_SLOT_SAMPLE, 0), r2, r3;
        for (i = 0; i < 5000u; i++)
            x[i] = sinf((float)i);
        w = wav_mem(x, 5000u, 44100, 1, &len);
        r2 = cl_slot_import(3, w, len, "odd", CL_SLOT_WAVETABLE, 0);
        free(w);
        img[0] ^= 0xFFu;
        r3 = cl_slot_load(3, img, cl_slot_size());
        check(r1 == -1 && r2 == -2 && r3 == -1 && cl_slot_kind(3) == CL_SLOT_EMPTY,
              "refused: not a WAV (%d), not a wavetable (%d), a damaged image (%d); the slot stays empty", r1, r2, r3);
    }
    {
        static const struct { const char *name; int note; } N[] = {{"pad_C3.wav", 48}, {"Bb2", 46}, {"F#-1 x", 6},
                                                                   {"BASS", -1}, {"take12", -1}, {"AC4", -1}};
        int ok = 1;
        for (i = 0; i < 2000u; i++)
            x[i] = sinf((float)i * 0.05f);
        w = wav_mem(x, 2000u, 44100, 1, &len);
        for (i = 0; i < sizeof N / sizeof N[0]; i++)
            ok &= cl_slot_import(3, w, len, N[i].name, CL_SLOT_SAMPLE, 0) == 0 &&
                  cl_slot_root(3) == (N[i].note < 0 ? 60 : N[i].note);
        free(w);
        check(ok, "a sample's root from a note in its name (pad_C3: 48, Bb2: 46, none: C4)");
    }
    /* USR5 and USR6: after the sets in SET / SRC (the sets keep their values), after USR4 in TABL */
    {
        int v5 = cl_slot_value(4, CL_SLOT_SAMPLE), v6 = cl_slot_value(5, CL_SLOT_WAVETABLE), m1, m2, m3;
        char n4[16], n5[16], n6[16];
        cl_param_info_t in;
        for (i = 0; i < n; i++)
            x[i] = sinf(2.0f * 3.14159265f * 440.0f * i / 44100.0f);
        w = wav_mem(x, n, 44100, 1, &len);
        r = cl_slot_import(4, w, len, "five_A4", CL_SLOT_SAMPLE, 1);
        free(w);
        for (i = 0; i < 4u * 2048u; i++)
            x[i] = (float)(i % 2048u) / 1024.0f - 1.0f;
        w = wav_mem(x, 4u * 2048u, 44100, 1, &len);
        r |= cl_slot_import(5, w, len, "six", CL_SLOT_WAVETABLE, 0);
        free(w);
        cl_set_sound(0, 4, 0);
        cl_param_info(0, e0, &in);
        snprintf(n4, sizeof n4, "%s", cl_param_text(0, e0, 4));
        snprintf(n5, sizeof n5, "%s", cl_param_text(0, e0, v5));
        cl_set(0, e0, v5);
        m1 = play_meter(0, 69);
        cl_set_sound(0, 8, 0);
        cl_set(0, e0, v5);
        m2 = play_meter(0, 69);
        cl_set_sound(1, 13, 0);
        snprintf(n6, sizeof n6, "%s", cl_param_text(1, e0, v6));
        cl_set(1, e0, v6);
        for (i = 0; i < 20u; i++)
            cl_tick();
        m3 = play_meter(1, 60);
        check(r == 0 && cl_slot_kind(4) == CL_SLOT_SAMPLE && cl_slot_kind(5) == CL_SLOT_WAVETABLE && in.max == v5 + 1 &&
              !strcmp(n5, "USR5") && !strcmp(n6, "USR6") && v6 == 21 && strncmp(n4, "USR", 3) && cl_slot_value(6, 0) == -1 &&
              m1 > 300 && m2 > 100 && m3 > 300 && slot_st.over == 0 && slot_st.bad == 0,
              "USR5 on SAMPLE (SET %d %s, meter %d) and GRAIN (meter %d), USR6 on WAVE (TABL %d %s, meter %d); SET 4 is still %s",
              v5, n5, m1, m2, v6, n6, m3, n4);
    }
    for (i = 0; i < CL_SLOTS; i++)
        cl_slot_clear((int)i);
    free(x);
    free(img);
    routing_default();
    cl_set_sound(0, 12, 0);
    cl_set_sound(1, 1, 0);
    quiet();
}

/* TIMBR (PORT_TIMBRE): on the engines that ignored the shape, or read it as the cutoff, it moves a value of its own */
static int eng_named(const char *name)
{
    int e;
    for (e = 0; e < cl_engines() && strcmp(cl_engine_name(e), name); e++)
        ;
    return e;
}
static void tmb_meas(int e, int mac, int v, double *bright, double *db)
{
    static float b[2 * 2048];
    double s = 0, d = 0;
    float last = 0;
    uint32_t k, i;
    quiet();
    cl_set_sound(0, e, 0);
    cl_set(0, P("MAC1"), 0);
    cl_set(0, P("MAC2"), 0);
    if (mac >= 0)
        cl_set(0, mac, v);
    for (k = 0; k < 5u; k++)
        cl_tick();
    midi3(0x90, 48, 100);
    for (k = 0; k < 14u; k++) {
        cl_tick();
        cl_render(b, 2048);
        if (k < 2u)
            continue;
        for (i = 0; i < 2048u; i++) {
            float x = b[2 * i] + b[2 * i + 1];
            s += (double)x * x;
            d += (double)(x - last) * (x - last);
            last = x;
        }
    }
    midi3(0x80, 48, 0);
    *bright = s > 0 ? d / s : 0;
    *db = 10.0 * log10(s / (12.0 * 2048.0) + 1e-12);
}
static void check_timbre(void)
{
    static const char *const E[] = {"ANALOG", "DIGITAL", "LOFI", "SAMPLE", "WHEEL", "PHYS", "ACID", "STRINGS", "MACRO",
                                    "WSEQ"};
    int m1 = P("MAC1"), m2 = P("MAC2"), ok = 1;
    uint32_t k;
    char what[400] = "";
    double b0, l0, b1, l1, r;
    routing_default();
    for (k = 0; k < sizeof E / sizeof E[0]; k++) {
        int e = eng_named(E[k]);
        tmb_meas(e, -1, 0, &b0, &l0);
        tmb_meas(e, m2, 63, &b1, &l1);
        r = b0 > 0 ? b1 / b0 : 0;
        if (!(fabs(log(r)) > 0.08 || fabs(l1 - l0) > 1.0))
            ok = 0;
        snprintf(what + strlen(what), sizeof what - strlen(what), " %s %.2f/%+.1f", E[k], r, l1 - l0);
    }
    check(ok, "TIMBR up changes every engine it now reaches:%s (brightness ratio / dB)", what);
    tmb_meas(eng_named("DIGITAL"), -1, 0, &b0, &l0);
    tmb_meas(eng_named("DIGITAL"), m1, -64, &b1, &l1);
    r = b1 / b0;
    tmb_meas(eng_named("DIGITAL"), m2, -64, &b1, &l1);
    check(r < 0.5 && fabs(b1 / b0 - 1) < 0.08, "DIGITAL: BRITE down darkens it (%.2f), TIMBR down does not (%.2f)", r, b1 / b0);
    tmb_meas(eng_named("WHEEL"), -1, 0, &b0, &l0);
    tmb_meas(eng_named("WHEEL"), m1, 63, &b1, &l1);
    r = b1 / b0;
    tmb_meas(eng_named("TERRAIN"), -1, 0, &b0, &l0);
    tmb_meas(eng_named("TERRAIN"), m2, -64, &b1, &l1);
    check(r > 1.5 && l1 > l0 - 30.0, "WHEEL: BRITE up brightens it (%.2f); TERRAIN: TIMBR down is not silence (%+.1f dB)",
          r, l1 - l0);
    quiet();
    routing_default();
    cl_set(0, m2, 0);
    cl_set_sound(0, 12, 0);
}

/* a sound change keeps the strip card's macros, drive, sends and insert mix; RST (cl_strip_reset): the sound's own,
 * the level kept, pan and filter centred */
static void check_keep(void)
{
    static const char *const K[] = {"MAC1", "MAC2", "MAC3", "MAC4", "DIST", "CHORUS", "DELAY", "REVERB", "INS_MIX"};
    int32_t own[9], v[9];
    int k, s, kept = 1, back = 1, lv = P("LEVEL"), pan = P("PAN"), flt = P("FILTER"), e0 = P("E0"), atk = P("ATK");
    int e, pr, eo, ao;
    quiet();
    cl_reset();                                   /* (each strip its first sound, loaded as the FM-1 loads it) */
    for (s = 0; s < CL_STRIPS; s++) {
        e = cl_engine(s);
        pr = cl_preset(s);
        for (k = 0; k < 9; k++)
            own[k] = cl_get(s, P(K[k]));
        for (k = 0; k < 9; k++) {
            v[k] = 37 + k;
            cl_set(s, P(K[k]), v[k]);
        }
        cl_set(s, lv, 77);
        cl_set(s, pan, -20);
        cl_set(s, flt, 15);
        cl_set_sound(s, (e + 1) % cl_engines(), 1);
        cl_set_sound(s, e, pr);
        for (k = 0; k < 9; k++)
            kept &= cl_get(s, P(K[k])) == v[k];
        kept &= cl_get(s, lv) == 77 && cl_get(s, pan) == -20 && cl_get(s, flt) == 15;
        cl_set(s, e0, cl_get(s, e0) == 0 ? 1 : 0);  /* (SOUND's edits: RST leaves them) */
        cl_set(s, atk, 99);
        eo = cl_get(s, e0);
        ao = cl_get(s, atk);
        cl_strip_reset(s);
        for (k = 0; k < 9; k++)
            back &= cl_get(s, P(K[k])) == own[k];
        back &= cl_get(s, lv) == 77 && cl_get(s, pan) == 0 && cl_get(s, flt) == 0 && cl_get(s, e0) == eo &&
                cl_get(s, atk) == ao && cl_engine(s) == e && cl_preset(s) == pr;
    }
    check(kept && back, "a sound change keeps the macros, drive, sends, insert mix (and level, pan, filter); RST: those "
          "as the sound loads them, pan and filter centred; the level, the sound and SOUND's edits kept (4 strips)");
    cl_reset();
    quiet();
}

/* the matrix's destinations: slots 7..12 named as 1..6 (the engine's values); which act (cl_mod_dest_ok) */
static void check_matrix_dests(void)
{
    int e, v, same = 1, d1 = P("M1_DST"), d7 = P("M12_DST"), wave = -1, smp = -1, dig = -1;
    for (e = 0; e < cl_engines(); e++) {
        char a[16], b[16];
        cl_set_sound(0, e, 0);
        for (v = 0; v < 15; v++) {
            snprintf(a, sizeof a, "%s", cl_param_text(0, d1, v));
            snprintf(b, sizeof b, "%s", cl_param_text(0, d7, v));
            same &= !strcmp(a, b);
        }
        if (!strcmp(cl_engine_name(e), "WAVE"))
            wave = e;
        if (!strcmp(cl_engine_name(e), "SAMPLE"))
            smp = e;
        if (!strcmp(cl_engine_name(e), "DIGITAL"))
            dig = e;
    }
    check(same, "the matrix's slots 7-12 name their destinations as slots 1-6 do (the engine's values)");
    cl_set_sound(0, wave, 0);
    v = !cl_mod_dest_ok(0, 0) && cl_mod_dest_ok(0, 1) && cl_mod_dest_ok(0, 6) && !cl_mod_dest_ok(0, 7) &&
        cl_mod_dest_ok(0, 8) && !cl_mod_dest_ok(0, 15);
    cl_set_sound(0, smp, 0);
    v &= !cl_mod_dest_ok(0, 7) && cl_mod_dest_ok(0, 8) && !cl_mod_dest_ok(0, 12) && !cl_mod_dest_ok(0, 14);
    cl_set_sound(0, dig, 0);
    v &= !cl_mod_dest_ok(0, 8) && cl_mod_dest_ok(0, 11);
    check(v, "matrix destinations that act: PITCH..LFO2 always; not WAVE's TABL, SAMPLE's SET or its unnamed values, "
          "DIGITAL's ratios; WAVE's POS, DIGITAL's IDX yes");
    cl_set_sound(0, 12, 0);
}

static void check_load(const char *dir)
{
    static const int CH[4][4] = {{36, 43, 48, 55}, {60, 64, 67, 71}, {57, 60, 64, 69}, {72, 76, 79, 84}};
    char path[512];
    stats_t st = {0};
    struct timespec t0, t1;
    double secs = 4.0, cpu;
    int s, k;
    quiet();
    routing_default();
    cl_set_sound(0, 12, 0);                       /* HYBRID */
    cl_set_sound(1, 19, 0);                       /* FMX */
    cl_set_sound(2, 21, 0);                       /* JUNO */
    cl_set_sound(3, 13, 0);                       /* WAVE */
    render(0.2, 0);
    if (dir) {
        snprintf(path, sizeof path, "%s/four_strips.wav", dir);
        wav_open(&cur_wav, path);
    }
    for (s = 0; s < CL_STRIPS; s++)
        for (k = 0; k < 4; k++)
            midi3(0x90 | (uint32_t)s, (uint32_t)CH[s][k], 100);
    clock_gettime(CLOCK_PROCESS_CPUTIME_ID, &t0);
    render(secs, &st);
    clock_gettime(CLOCK_PROCESS_CPUTIME_ID, &t1);
    for (s = 0; s < CL_STRIPS; s++)
        for (k = 0; k < 4; k++)
            midi3(0x80 | (uint32_t)s, (uint32_t)CH[s][k], 0);
    render(1.0, &st);
    wav_close(&cur_wav);
    cpu = (t1.tv_sec - t0.tv_sec) + (t1.tv_nsec - t0.tv_nsec) * 1e-9;
    check(st.bad == 0 && st.over == 0 && st.peak > 0.05,
          "four strips, four-note chords (HYBRID FMX JUNO WAVE): bounded (peak %.2f), %.1f %% of real time here, load %d %% (peak %d %%), %u voices shed",
          st.peak, 100.0 * cpu / secs, cl_load(), cl_load_peak(), cl_shed());
    quiet();
}

static int cmd_check(const char *dir)
{
    cl_init(1234);
    initial_state = malloc(cl_state_size());
    cl_state_save(initial_state, cl_state_size());
    check(cl_engines() == 23, "23 engines");
    check_params();
    check_cc();
    check_routing();
    check_octave();
    check_program_change();
    check_arp();
    check_wave_strips();
    check_state();
    check_reset();
    check_slots();
    check_timbre();
    check_keep();
    check_matrix_dests();
    check_load(dir);
    check_sounds(dir);
    printf("port: %s (%d failed)\n", fails ? "FAILED" : "all passed", fails);
    return fails != 0;
}

/* ------------------------------------------------------------------ threads */
static volatile int run_audio = 1, stall_audio, audio_done;
static uint32_t late, bursts;
static double worst_us;
static void *audio_thread(void *arg)
{
    static float b[2 * 192];
    struct timespec next;
    (void)arg;
    clock_gettime(CLOCK_MONOTONIC, &next);
    while (run_audio) {
        struct timespec a, z;
        double us;
        next.tv_nsec += 192L * 1000000000L / CL_RATE;
        while (next.tv_nsec >= 1000000000L)
            next.tv_nsec -= 1000000000L, next.tv_sec++;
        clock_nanosleep(CLOCK_MONOTONIC, TIMER_ABSTIME, &next, 0);
        if (stall_audio)
            continue;
        clock_gettime(CLOCK_MONOTONIC, &a);
        cl_render(b, 192);
        clock_gettime(CLOCK_MONOTONIC, &z);
        us = (z.tv_sec - a.tv_sec) * 1e6 + (z.tv_nsec - a.tv_nsec) * 1e-3;
        if (us > worst_us)
            worst_us = us;
        late += us > 192e6 / CL_RATE;
        bursts++;
    }
    audio_done = 1;
    return 0;
}
static void *midi_thread(void *arg)
{
    uint32_t i = 0;
    (void)arg;
    while (run_audio) {
        uint32_t ch = i % 4u, n = 48u + (i * 7u) % 36u;
        midi3(0x90 | ch, n, 90);
        nanosleep(&(struct timespec){0, 3000000}, 0);
        midi3(0x80 | ch, n, 0);
        if (!(i % 13u))
            midi3(0xB0 | ch, 16u + i % 4u, i % 128u);
        if (!(i % 29u))
            midi3(0xE0 | ch, 0, 64u + i % 32u);
        i++;
    }
    return 0;
}
static double now_s(void)
{
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec + t.tv_nsec * 1e-9;
}
/* a slot filled while every strip may be playing it (SAMPLE / GRAIN / WAVE come round in the engine changes) */
static void thread_slot_import(uint32_t i)
{
    static float x[8192];
    size_t len;
    uint32_t j;
    uint8_t *w;
    for (j = 0; j < 8192u; j++)
        x[j] = sinf((float)j * (0.01f + 0.002f * (float)(i % 7u)));
    w = wav_mem(x, i & 1u ? 8192u : 2048u, 44100, 1, &len);
    cl_slot_import((int)(i % 4u), w, len, "t", i & 1u ? CL_SLOT_SAMPLE : CL_SLOT_WAVETABLE, (int)(i & 2u));
    free(w);
    if (i % 5u == 0)
        cl_slot_clear((int)((i / 5u) % 4u));
}
static int cmd_threads(double secs)
{
    pthread_t a, m;
    double t0, worst_call = 0;
    uint32_t i = 0;
    cl_init(0);
    cl_audio_running(1);
    pthread_create(&a, 0, audio_thread, 0);
    pthread_create(&m, 0, midi_thread, 0);
    t0 = now_s();
    while (now_s() - t0 < secs) {               /* the control thread: sounds, engines, parameters, ticks */
        int s = (int)(i % 4u);
        double c0 = now_s(), d;
        if (i % 37u == 36u)
            cl_reset();
        else if (i % 11u == 10u)
            cl_engine_reset(s);
        else if (i % 13u == 12u)
            thread_slot_import(i);
        else if (i % 5u == 0)
            cl_set_engine(s, (int)((i / 5u) % 23u));
        else
            cl_set_preset(s, (int)(i % 7u));
        cl_set(s, (int)(i % (uint32_t)cl_param_count()), (int32_t)(i % 100u));
        cl_tick();
        d = now_s() - c0;
        if (d > worst_call)
            worst_call = d;
        nanosleep(&(struct timespec){0, 20000000}, 0);
        i++;
    }
    check(bursts > 0, "%.0f s with a real-time audio thread, MIDI and %u control changes: %u bursts, %u late, worst %.0f us, worst control call %.1f ms",
          secs, i, bursts, late, worst_us, worst_call * 1e3);
    stall_audio = 1;                               /* the stream lost without a word: control must not hang */
    nanosleep(&(struct timespec){0, 50000000}, 0);
    {
        double c0 = now_s();
        int k;
        for (k = 0; k < 40; k++) {
            cl_set_sound(k % 4, k % 23, 0);
            cl_tick();
        }
        check(now_s() - c0 < 5.0, "audio stalled: 40 new sounds still return (%.2f s)", now_s() - c0);
    }
    run_audio = 0;
    pthread_join(a, 0);
    pthread_join(m, 0);
    cl_audio_running(0);
    printf("port: %s (%d failed)\n", fails ? "FAILED" : "all passed", fails);
    return fails != 0;
}

/* ------------------------------------------------------------------ midi file */
static uint32_t be32(const uint8_t *p) { return (uint32_t)p[0] << 24 | p[1] << 16 | p[2] << 8 | p[3]; }
static uint32_t vlq(const uint8_t *p, size_t *o, size_t n)
{
    uint32_t v = 0;
    while (*o < n) {
        uint8_t b = p[(*o)++];
        v = v << 7 | (b & 127u);
        if (!(b & 128u))
            break;
    }
    return v;
}
typedef struct {
    uint64_t tick;
    uint32_t order;
    uint8_t m[3], len, tempo;
    uint32_t us;
} ev_t;
static int ev_cmp(const void *a, const void *b)
{
    const ev_t *x = a, *y = b;
    return x->tick < y->tick ? -1 : x->tick > y->tick ? 1 : x->order < y->order ? -1 : x->order > y->order;
}
static int cmd_midi(const char *in, const char *out)
{
    FILE *f = fopen(in, "rb");
    uint8_t *d;
    long n;
    size_t o;
    uint32_t ntrk, div, t, nev = 0, cap = 1024;
    ev_t *ev = malloc(sizeof(ev_t) * cap);
    if (!f)
        return fprintf(stderr, "cannot read %s\n", in), 1;
    fseek(f, 0, SEEK_END);
    n = ftell(f);
    fseek(f, 0, SEEK_SET);
    d = malloc((size_t)n);
    if (fread(d, 1, (size_t)n, f) != (size_t)n || n < 14 || memcmp(d, "MThd", 4))
        return fprintf(stderr, "not a MIDI file\n"), 1;
    fclose(f);
    ntrk = (uint32_t)(d[10] << 8 | d[11]);
    div = (uint32_t)(d[12] << 8 | d[13]);
    if (div & 0x8000u || !div)
        return fprintf(stderr, "SMPTE time not supported\n"), 1;
    o = 8 + be32(d + 4);
    for (t = 0; t < ntrk && o + 8 <= (size_t)n; t++) {
        size_t end = o + 8 + be32(d + o + 4), p = o + 8;
        uint64_t tick = 0;
        uint8_t run = 0;
        if (memcmp(d + o, "MTrk", 4) || end > (size_t)n)
            break;
        while (p < end) {
            uint8_t st;
            tick += vlq(d, &p, end);
            if (p >= end)
                break;
            st = d[p];
            if (st & 0x80u)
                p++;
            else
                st = run;
            if (st == 0xFFu) {
                uint8_t type = d[p++];
                uint32_t l = vlq(d, &p, end);
                if (type == 0x51 && l == 3) {
                    if (nev == cap)
                        ev = realloc(ev, sizeof(ev_t) * (cap *= 2));
                    ev[nev] = (ev_t){tick, nev, {0}, 0, 1, (uint32_t)(d[p] << 16 | d[p + 1] << 8 | d[p + 2])};
                    nev++;
                }
                p += l;
            } else if (st == 0xF0u || st == 0xF7u) {
                p += vlq(d, &p, end);
            } else {
                uint8_t len = (st & 0xF0u) == 0xC0u || (st & 0xF0u) == 0xD0u ? 2 : 3;
                run = st;
                if (nev == cap)
                    ev = realloc(ev, sizeof(ev_t) * (cap *= 2));
                ev[nev] = (ev_t){tick, nev, {st, d[p], len > 2 ? d[p + 1] : 0}, len, 0, 0};
                nev++;
                p += len - 1u;
            }
        }
        o = end;
    }
    qsort(ev, nev, sizeof *ev, ev_cmp);
    cl_init(1);
    routing_default();
    if (wav_open(&cur_wav, out))
        return fprintf(stderr, "cannot write %s\n", out), 1;
    {
        uint64_t last = 0;
        double us_per_tick = 500000.0 / div, pend = 0;
        uint32_t i;
        for (i = 0; i < nev; i++) {
            pend += (double)(ev[i].tick - last) * us_per_tick * 1e-6;
            last = ev[i].tick;
            if (pend > 0) {
                render(pend, 0);
                pend = 0;
            }
            if (ev[i].tempo)
                us_per_tick = (double)ev[i].us / div;
            else
                cl_midi(ev[i].m, ev[i].len);
        }
        cl_all_notes_off();
        render(3.0, 0);
    }
    wav_close(&cur_wav);
    printf("midi: %u events -> %s (%.1f s)\n", nev, out, cur_wav.frames / (double)CL_RATE);
    free(ev);
    free(d);
    return 0;
}

/* ---- clipper_cli impact: how much BRITE and TIMBR change each factory sound (the strip faders' shade, the app) */
#define IM_FFT 4096u
#define IM_NB 30                                    /* third-octave bands from 31.5 Hz */
static void im_fft(float *re, float *im, uint32_t n)
{
    uint32_t i, j = 0, len, k;
    for (i = 1; i < n; i++) {
        uint32_t bit = n >> 1;
        for (; j & bit; bit >>= 1)
            j ^= bit;
        j ^= bit;
        if (i < j) {
            float t = re[i]; re[i] = re[j]; re[j] = t;
            t = im[i]; im[i] = im[j]; im[j] = t;
        }
    }
    for (len = 2; len <= n; len <<= 1) {
        double a = -2.0 * 3.14159265358979 / len;
        for (i = 0; i < n; i += len)
            for (k = 0; k < len / 2u; k++) {
                float wr = (float)cos(a * k), wi = (float)sin(a * k);
                float xr = re[i + k + len / 2u] * wr - im[i + k + len / 2u] * wi;
                float xi = re[i + k + len / 2u] * wi + im[i + k + len / 2u] * wr;
                re[i + k + len / 2u] = re[i + k] - xr, im[i + k + len / 2u] = im[i + k] - xi;
                re[i + k] += xr, im[i + k] += xi;
            }
    }
}
/* a child of the prepared state: the macro set, a chord held 0.8 s; its third-octave spectrum (energy) */
static void im_child(int mac, int v, double *band)
{
    static float x[2 * 36864], re[IM_FFT], im[IM_FFT];
    uint32_t i, f, k, n = 36864u;
    if (mac >= 0)
        cl_set(0, mac, v);
    for (i = 0; i < 4u; i++)
        cl_tick();
    midi3(0x90, 48, 100);
    midi3(0x90, 55, 90);
    midi3(0x90, 64, 80);
    for (i = 0; i < n; i += 2048u) {
        if (!(i % 4096u))
            cl_tick();
        cl_render(x + 2 * i, 2048);
    }
    memset(band, 0, IM_NB * sizeof *band);
    for (f = 0; f + IM_FFT <= n; f += IM_FFT / 2u) {
        for (i = 0; i < IM_FFT; i++) {
            float w = 0.5f - 0.5f * cosf(2.0f * 3.14159265f * i / IM_FFT);
            re[i] = (x[2 * (f + i)] + x[2 * (f + i) + 1]) * w;
            im[i] = 0;
        }
        im_fft(re, im, IM_FFT);
        for (k = 1; k < IM_FFT / 2u; k++) {
            double hz = (double)k * CL_RATE / IM_FFT, b = 3.0 * log2(hz / 31.5);
            int bi = (int)floor(b + 0.5);
            if (bi >= 0 && bi < IM_NB)
                band[bi] += (double)re[k] * re[k] + (double)im[k] * im[k];
        }
    }
}
static int im_run(int mac, int v, double *band)
{
    int fd[2], st;
    pid_t pid;
    if (pipe(fd))
        return -1;
    fflush(stdout);
    pid = fork();
    if (pid < 0)
        return -1;
    if (!pid) {
        double b[IM_NB];
        close(fd[0]);
        im_child(mac, v, b);
        if (write(fd[1], b, sizeof b) != (ssize_t)sizeof b)
            _exit(1);
        _exit(0);
    }
    close(fd[1]);
    {
        size_t got = 0;
        while (got < IM_NB * sizeof *band) {
            ssize_t r = read(fd[0], (char *)band + got, IM_NB * sizeof *band - got);
            if (r <= 0)
                break;
            got += (size_t)r;
        }
        close(fd[0]);
        waitpid(pid, &st, 0);
        return got == IM_NB * sizeof *band ? 0 : -1;
    }
}
/* the spectra's distance in dB (rms over the bands within 60 dB of the loudest) */
static double im_dist(const double *a, const double *b)
{
    double top = 1e-30, s = 0;
    int k, nb = 0;
    for (k = 0; k < IM_NB; k++) {
        top = a[k] > top ? a[k] : top;
        top = b[k] > top ? b[k] : top;
    }
    for (k = 0; k < IM_NB; k++) {
        double fl = top * 1e-6, da = 10 * log10((a[k] > fl ? a[k] : fl) / top), db = 10 * log10((b[k] > fl ? b[k] : fl) / top);
        if (a[k] > fl || b[k] > fl) {
            s += (da - db) * (da - db);
            nb++;
        }
    }
    return nb ? sqrt(s / nb) : 0;
}
#define IM_LITTLE 1.0                               /* dB: below, no change; below IM_STRONG, a little */
#define IM_STRONG 3.0
static int im_level(double d) { return d < IM_LITTLE ? 0 : d < IM_STRONG ? 1 : 2; }
static int cmd_impact(int verbose)
{
    int e, p, mac[2], total = 0, k;
    int count[2][3] = {{0}};
    cl_init(1);
    mac[0] = P("MAC1");
    mac[1] = P("MAC2");
    solo_strip(0);
    printf("/* SPDX-License-Identifier: GPL-3.0-only */\n"
           "/* Generated by `clipper_cli impact` (tests/port/clipper_cli.c): how much BRITE (bits 0-1) and TIMBR (bits 2-3)\n"
           " * change each factory sound, all the way down or up: 0 not audibly, 1 a little, 2 clearly (the strip faders'\n"
           " * shade). A chord held 0.8 s, third-octave spectra; under %.1f dB rms: 0, under %.1f: 1. Do not edit. */\n",
           IM_LITTLE, IM_STRONG);
    printf("static const uint8_t CL_MACRO_IMPACT[] = {\n");
    for (e = 0; e < cl_engines(); e++) {
        printf("    /* %s */", cl_engine_name(e));
        for (p = 0; p < cl_presets(e); p++) {
            double b0[IM_NB], b[IM_NB];
            int lv[2], m;
            quiet();
            cl_set_sound(0, e, p);
            cl_strip_reset(0);                     /* (the sound as it loads: its own sends and macros) */
            render(0.05, 0);
            if (im_run(-1, 0, b0))
                return 1;
            for (m = 0; m < 2; m++) {
                double d1, d2;
                if (im_run(mac[m], -64, b))
                    return 1;
                d1 = im_dist(b0, b);
                if (im_run(mac[m], 63, b))
                    return 1;
                d2 = im_dist(b0, b);
                lv[m] = im_level(d1 > d2 ? d1 : d2);
                count[m][lv[m]]++;
                if (verbose)
                    fprintf(stderr, "%-8s %-16s %s %5.1f %5.1f -> %d\n", cl_engine_name(e), cl_preset_name(e, p),
                            m ? "TIMBR" : "BRITE", d1, d2, lv[m]);
            }
            printf("%s%d,", p % 16 ? " " : "\n    ", lv[0] | lv[1] << 2);
            total++;
        }
        printf("\n");
    }
    printf("};\n/* %d sounds; BRITE: %d none, %d little, %d clear; TIMBR: %d none, %d little, %d clear */\n", total,
           count[0][0], count[0][1], count[0][2], count[1][0], count[1][1], count[1][2]);
    for (k = 0; k < 2; k++)
        fprintf(stderr, "%s: %d none, %d little, %d clear\n", k ? "TIMBR" : "BRITE", count[k][0], count[k][1], count[k][2]);
    return 0;
}

int main(int argc, char **argv)
{
    if (argc >= 2 && !strcmp(argv[1], "check"))
        return cmd_check(argc > 2 ? argv[2] : 0);
    if (argc >= 2 && !strcmp(argv[1], "threads"))
        return cmd_threads(argc > 2 ? atof(argv[2]) : 5.0);
    if (argc >= 4 && !strcmp(argv[1], "midi"))
        return cmd_midi(argv[2], argv[3]);
    if (argc >= 2 && !strcmp(argv[1], "impact"))
        return cmd_impact(argc > 2);
    fprintf(stderr, "usage: clipper_cli check [DIR] | threads [SECS] | midi IN.mid OUT.wav | impact [-v] > firmware/port/macro_impact.h\n");
    return 2;
}
