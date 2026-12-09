/* SPDX-License-Identifier: GPL-3.0-only */
/* Clipper for Android: the six user slots (USR1..USR6), filled from WAV files on the tablet. Included at the end of
 * clipper_core.c (one compilation unit with the firmware).
 *
 * A slot holds what the FM-1's editor sends one (eng_sample.c, eng_wave.c, tools/sampleio.py, web/editor.html):
 *   a sample: an "FSMP" header and IMA ADPCM at 22050 Hz, one zone across the keyboard (SAMPLE SET / GRAIN SRC
 *     USR1..6), up to ~7.3 s; one-shot, or looped while the key is held;
 *   a wavetable: an "FWTB" header and 16 frames of harmonics 1..128 (WAVE TABL USR1..6), from a WAV of single
 *     cycles (Serum's 2048 points a frame, or one cycle).
 * The conversions follow tools/sampleio.py (resample, to_int16, ima_encode, user_slot, note_from_name) and the
 * editor's WT.fromWave. The slots are the app's (one set, like the FM-1's flash): it keeps their images in files. */

#define SL_SIZE SMP_USER_SIZE                      /* 80 KiB a slot */
#define SL_RATE 22050u
#define SL_MAX_DATA (SL_SIZE - SMP_USER_DATA)
#define SL_MAX_SAMPLES (2u * SL_MAX_DATA)          /* ~7.3 s at 22050 Hz */

static int cl_slots_ok;                            /* the zones' 32-bit offsets from SMP_DATA reach the slots */

static void slots_init(void)
{
    uintptr_t a = (uintptr_t)SMP_DATA, b = (uintptr_t)&cl_slots[0][0];
    cl_slots_ok = b > a && (uint64_t)(b - a) + sizeof cl_slots < 0xFFFFFFF0u;
}

static uint32_t sl_crc32(const uint8_t *p, uint32_t n)
{
    uint32_t c = 0xFFFFFFFFu, k;
    while (n--) {
        c ^= *p++;
        for (k = 0; k < 8u; k++)
            c = c & 1u ? (c >> 1) ^ 0xEDB88320u : c >> 1;
    }
    return ~c;
}
static uint32_t rd16(const uint8_t *p) { return (uint32_t)p[0] | (uint32_t)p[1] << 8; }
static uint32_t rd32(const uint8_t *p) { return rd16(p) | rd16(p + 2) << 16; }

/* ---- WAV: PCM 8 / 16 / 24 / 32 bit or float, any channels, mixed to mono (sampleio.read_any_wav) */
typedef struct {
    float *x;
    uint32_t n, rate, frame_hint;                  /* frame_hint: Serum's "clm " chunk ("<!>2048"), else 0 */
} sl_wav_t;

static int wav_read(const uint8_t *d, uint32_t len, sl_wav_t *w)
{
    uint32_t i = 12, fmt = 0, data = 0, dlen = 0, tag, nch, bits, bps, frame, nfr, f, c;
    memset(w, 0, sizeof *w);
    if (len < 12 || memcmp(d, "RIFF", 4) || memcmp(d + 8, "WAVE", 4))
        return -1;
    while (i + 8u <= len) {                        /* the first of each chunk */
        uint32_t n = rd32(d + i + 4);
        if (!memcmp(d + i, "fmt ", 4) && !fmt && i + 8u + 16u <= len)
            fmt = i + 8u;
        if (!memcmp(d + i, "data", 4) && !data) {
            data = i + 8u;
            dlen = n;
        }
        if (n > len)
            break;
        i += 8u + n + (n & 1u);
    }
    if (!fmt || !data)
        return -1;
    tag = rd16(d + fmt);
    nch = rd16(d + fmt + 2);
    w->rate = rd32(d + fmt + 4);
    bits = rd16(d + fmt + 14);
    if (tag == 0xFFFEu && fmt + 26u <= len)
        tag = rd16(d + fmt + 24);
    bps = bits / 8u;
    if ((tag != 1u && tag != 3u) || !nch || !bps || bps > 4u || (tag == 3u && bps != 4u) || !w->rate)
        return -1;
    if (dlen > len - data)
        dlen = len - data;                         /* (a truncated data chunk is fine) */
    frame = bps * nch;
    nfr = dlen / frame;
    if (!nfr)
        return -4;
    w->x = malloc(nfr * sizeof(float));
    if (!w->x)
        return -5;
    for (f = 0; f < nfr; f++) {
        float acc = 0;
        for (c = 0; c < nch; c++) {
            const uint8_t *p = d + data + f * frame + c * bps;
            float v;
            if (tag == 3u) {
                uint32_t u = rd32(p);
                memcpy(&v, &u, 4);
            } else if (bps == 1u) {
                v = ((float)p[0] - 128.0f) / 128.0f;
            } else if (bps == 2u) {
                v = (float)(int16_t)rd16(p) / 32768.0f;
            } else if (bps == 3u) {
                v = (float)(int32_t)((uint32_t)p[0] << 8 | (uint32_t)p[1] << 16 | (uint32_t)p[2] << 24) / 2147483648.0f;
            } else {
                v = (float)(int32_t)rd32(p) / 2147483648.0f;
            }
            if (!(v == v) || v > 4.0f || v < -4.0f)  /* (NaN, wild floats) */
                v = 0;
            acc += v;
        }
        w->x[f] = acc / (float)nch;
    }
    w->n = nfr;
    for (i = 0; i + 4u < (len < 4096u ? len : 4096u); i++)   /* Serum: "clm " ... "<!>2048" */
        if (d[i] == '<' && d[i + 1] == '!' && d[i + 2] == '>') {
            uint32_t v = 0, k = i + 3u;
            while (k < len && k < i + 8u && d[k] >= '0' && d[k] <= '9')
                v = v * 10u + (uint32_t)(d[k++] - '0');
            if (v >= 32u && v <= 8192u)
                w->frame_hint = v;
            break;
        }
    return 0;
}

/* sampleio.resample: a moving average over the ratio (down), then linear interpolation. *out: malloc'd */
static float *sl_resample(const float *x, uint32_t n, uint32_t sr, uint32_t to, uint32_t *out_n)
{
    double step = (double)sr / to, p = 0;
    uint32_t k = 1, i, m = 0, cap;
    float *y = 0, *o;
    if (sr > to) {
        double r = (double)sr / to, fl = floor(r), fr = r - fl;
        k = (uint32_t)(fr > 0.5 ? fl + 1 : fr < 0.5 ? fl : ((uint32_t)fl % 2u ? fl + 1 : fl));   /* (Python's round) */
        if (k < 1u)
            k = 1u;
    }
    if (k > 1u) {
        y = malloc(n * sizeof(float));
        if (!y)
            return 0;
        for (i = 0; i < n; i++) {
            double s = 0;
            uint32_t j;
            for (j = i; j < i + k && j < n; j++)
                s += x[j];
            y[i] = (float)(s / k);
        }
        x = y;
    }
    cap = (uint32_t)((double)n / step) + 2u;
    o = malloc(cap * sizeof(float));
    if (o)
        while (n > 1u && p < (double)(n - 1u) && m < cap) {
            uint32_t a = (uint32_t)p;
            double f = p - a;
            o[m++] = (float)(x[a] * (1 - f) + x[a + 1] * f);
            p += step;
        }
    free(y);
    *out_n = m;
    return o;
}

/* "C4" / "F#3" / "Bb2" in a file name, C4 = 60 (sampleio.note_from_name), else -1 */
static int sl_note_from_name(const char *s)
{
    int i, n = s ? (int)strlen(s) : 0;
    for (i = 0; i < n; i++) {
        int pc, j = i + 1, oct, neg = 0;
        static const int PC[7] = {9, 11, 0, 2, 4, 5, 7};   /* A B C D E F G */
        char c = s[i];
        if (c < 'A' || c > 'G' || (i > 0 && ((s[i - 1] >= 'A' && s[i - 1] <= 'Z') || (s[i - 1] >= 'a' && s[i - 1] <= 'z'))))
            continue;
        pc = PC[c - 'A'];
        if (j < n && (s[j] == '#' || s[j] == 'b'))
            pc += s[j++] == '#' ? 1 : -1;
        if (j < n && s[j] == '-')
            neg = 1, j++;
        if (j >= n || s[j] < '0' || s[j] > '9' || (j + 1 < n && s[j + 1] >= '0' && s[j + 1] <= '9'))
            continue;
        oct = neg ? -(s[j] - '0') : s[j] - '0';
        return clamp((oct + 1) * 12 + pc, 0, 127);
    }
    return -1;
}

/* the slot's name: 8 printable characters, upper case */
static void sl_name(char out[8], const char *name)
{
    uint32_t i, k = 0;
    memset(out, 0, 8);
    for (i = 0; name && name[i] && k < 8u; i++) {
        char c = name[i];
        if (c == '.')
            break;                                 /* (the file's extension) */
        if (c >= 'a' && c <= 'z')
            c = (char)(c - 32);
        if (c >= 0x20 && c <= 0x7E)
            out[k++] = c;
    }
}

/* put an image (header at 0, data at +512) into slot k: the audio waits; what plays the slots lets go */
static void sl_install(uint32_t k, const uint8_t *img, uint32_t len)
{
    uint32_t s;
    pthread_mutex_lock(&ctl_lock);
    fm1_irq_off();
    usr_nz[k] = 0;                                 /* (no voice takes the slot meanwhile) */
    wt_user_ok[k] = 0;
    memset(cl_slots[k], 0, SL_SIZE);
    if (img)
        memcpy(cl_slots[k], img, len < SL_SIZE ? len : SL_SIZE);
    smp_user_scan(k);                              /* (and wt_user_scan: WAVE's tables of the slot built again) */
    for (s = 0; s < NPART; s++) {
        uint32_t e = trk[s].eng_req % NENGINES;
        if (e == 4u || e == ENGI_GRAIN || e == ENGI_WAVE)   /* SAMPLE, GRAIN, WAVE */
            panic_req |= (uint8_t)(1u << s);
    }
    fm1_irq_on();
    for (s = 0; s < NPART; s++)
        bump((int)s);                              /* (the screen reads the SET / SRC / TABL names again) */
    pthread_mutex_unlock(&ctl_lock);
}

/* ---- a sample (sampleio.user_slot, one zone) */
static int sl_sample(uint32_t k, const sl_wav_t *w, const char *name, int root, int loop)
{
    uint32_t n = 0, i, shortened = 0;
    float *x = sl_resample(w->x, w->n, w->rate, SL_RATE, &n), pk = 1e-9f;
    uint8_t *img;
    int32_t pred = 0, idx = 0;
    smp_user_hdr_t *h;
    smp_zone_t *z;
    if (!x)
        return -5;
    if (n < 64u) {
        free(x);
        return -4;
    }
    if (n > SL_MAX_SAMPLES) {                      /* too long: the first ~7.3 s, a 10 ms fade at the end */
        uint32_t fade = SL_RATE / 100u;
        n = SL_MAX_SAMPLES;
        for (i = 0; i < fade; i++)
            x[n - 1u - i] *= (float)i / fade;
        shortened = 1;
    }
    for (i = 0; i < n; i++)
        pk = fabsf(x[i]) > pk ? fabsf(x[i]) : pk;
    img = calloc(1, SL_SIZE);
    if (!img) {
        free(x);
        return -5;
    }
    for (i = 0; i < n; i++) {                      /* to_int16 (peak 30000), then ima_encode from (0, 0) */
        int32_t v = (int32_t)(x[i] / pk * 30000.0f), step = IMA_STEP[idx], diff, vd, code = 0;
        v = clamp(v, -32768, 32767);
        diff = v - pred;
        if (diff < 0)
            code = 8, diff = -diff;
        vd = step >> 3;
        if (diff >= step)
            code |= 4, diff -= step, vd += step;
        if (diff >= step >> 1)
            code |= 2, diff -= step >> 1, vd += step >> 1;
        if (diff >= step >> 2)
            code |= 1, vd += step >> 2;
        pred = clamp(code & 8 ? pred - vd : pred + vd, -32768, 32767);
        idx = clamp(idx + IMA_IDX[code & 7], 0, 88);
        img[SMP_USER_DATA + i / 2u] |= (uint8_t)(i & 1u ? code << 4 : code);
    }
    free(x);
    h = (smp_user_hdr_t *)img;
    h->magic = SMP_USER_MAGIC;
    h->version = 1;
    h->nz = 1;
    sl_name(h->name, name);
    h->data_len = (n + 1u) / 2u;
    h->crc = sl_crc32(img + SMP_USER_DATA, h->data_len);
    z = &h->zone[0];
    z->off = 0;
    z->n = n;
    z->ls = 0;
    z->le = n - 1u;
    z->rate = (uint32_t)((uint64_t)SL_RATE * 65536u / 44100u);   /* (22050 / 44100: 32768, as user_slot's round) */
    z->root16 = (int16_t)(clamp(root, 0, 127) * 16);
    z->pred = 0;                                   /* the ADPCM state at the loop start (sample 0) */
    z->idx = 0;
    z->lo = 0;
    z->hi = 127;
    z->looped = loop ? (uint8_t)SMP_LOOP_HELD : 0u;
    sl_install(k, img, SMP_USER_DATA + h->data_len);
    free(img);
    return usr_nz[k] ? (int)shortened : -6;
}

/* ---- a wavetable (the editor's WT.fromWave) */
static int sl_frame_len(uint32_t n, uint32_t hint)
{
    static const uint32_t K[3] = {1024u, 512u, 256u};
    uint32_t i;
    if (hint >= 32u && n % hint == 0)
        return (int)hint;
    if (n % 2048u == 0)
        return 2048;
    if (n <= 4096u)
        return (int)n;                             /* one cycle */
    for (i = 0; i < 3u; i++)
        if (n % K[i] == 0)
            return (int)K[i];
    return -1;
}
static int sl_wavetable(uint32_t k, const sl_wav_t *w, const char *name)
{
    int fl = sl_frame_len(w->n, w->frame_hint);
    uint32_t len, nsrc, H, f, h, nn, hm;
    uint8_t *img;
    int16_t *spec;
    wt_user_hdr_t *hd;
    static double ct[512], st[512];
    double a[WT_NH + 1], b[WT_NH + 1];
    if (fl < 16)
        return -2;
    len = (uint32_t)fl;
    nsrc = w->n / len;
    H = len / 2u - 1u < WT_NH ? len / 2u - 1u : WT_NH;
    for (nn = 0; nn < 512u; nn++) {
        ct[nn] = cos(2 * M_PI * nn / 512);
        st[nn] = sin(2 * M_PI * nn / 512);
    }
    img = calloc(1, SL_SIZE);
    if (!img)
        return -5;
    spec = (int16_t *)(img + SMP_USER_DATA);
    for (f = 0; f < WT_NF; f++) {
        uint32_t src = (uint32_t)lround((double)f * (nsrc - 1u) / (WT_NF - 1u)), o = src * len;
        double pk = 0, g;
        memset(a, 0, sizeof a);
        memset(b, 0, sizeof b);
        for (h = 1; h <= H; h++) {                 /* the harmonic's cosine and sine terms */
            double c = 0, s = 0, kk = 2 * M_PI * h / len;
            for (nn = 0; nn < len; nn++) {
                c += w->x[o + nn] * cos(kk * nn);
                s += w->x[o + nn] * sin(kk * nn);
            }
            a[h] = c * 2 / len;
            b[h] = s * 2 / len;
        }
        for (hm = 128u; hm >= 2u; hm >>= 1)        /* the highest peak of the band-limited copies */
            for (nn = 0; nn < 512u; nn++) {
                double v = 0;
                for (h = 1; h <= (hm < H ? hm : H); h++)
                    v += a[h] * ct[(h * nn) & 511u] + b[h] * st[(h * nn) & 511u];
                pk = fabs(v) > pk ? fabs(v) : pk;
            }
        g = pk > 1e-9 ? 0.9 / pk : 0;
        for (h = 1; h <= WT_NH; h++) {
            spec[(f * WT_NH + h - 1u) * 2u] = (int16_t)clamp((int32_t)lround(a[h] * g * 32767), -32767, 32767);
            spec[(f * WT_NH + h - 1u) * 2u + 1u] = (int16_t)clamp((int32_t)lround(b[h] * g * 32767), -32767, 32767);
        }
    }
    hd = (wt_user_hdr_t *)img;
    hd->magic = WT_USER_MAGIC;
    hd->version = 1;
    hd->nf = WT_NF;
    hd->nh = WT_NH;
    sl_name(hd->name, name);
    hd->data_len = WT_USER_LEN;
    hd->crc = sl_crc32(img + SMP_USER_DATA, WT_USER_LEN);
    sl_install(k, img, SMP_USER_DATA + WT_USER_LEN);
    free(img);
    return wt_user_ok[k] ? 0 : -6;
}

/* ---- the interface (clipper_core.h) */
int cl_slot_import(int k, const uint8_t *wav, size_t len, const char *name, int kind, int loop)
{
    sl_wav_t w;
    int r, root;
    if (!cl_ready || k < 0 || k >= SMP_NSLOTS || !wav || len > 0x7FFFFFFFu)
        return -1;
    if (!cl_slots_ok)
        return -3;
    r = wav_read(wav, (uint32_t)len, &w);
    if (r)
        return r;
    if (kind == CL_SLOT_WAVETABLE) {
        r = sl_wavetable((uint32_t)k, &w, name);
    } else {
        root = sl_note_from_name(name);
        r = sl_sample((uint32_t)k, &w, name, root >= 0 ? root : 60, loop);
    }
    free(w.x);
    return r;
}

int cl_slot_kind(int k)
{
    if (!cl_ready || k < 0 || k >= SMP_NSLOTS)
        return CL_SLOT_EMPTY;
    return wt_user_ok[k] ? CL_SLOT_WAVETABLE : usr_nz[k] ? CL_SLOT_SAMPLE : CL_SLOT_EMPTY;
}

const char *cl_slot_name(int k)
{
    static char nm[9];
    nm[0] = 0;
    if (cl_slot_kind(k) != CL_SLOT_EMPTY) {
        memcpy(nm, cl_slots[k] + 8, 8);            /* (the name: +8 in both headers) */
        nm[8] = 0;
    }
    return nm;
}

int cl_slot_seconds_x10(int k)                     /* a sample's length in tenths of a second */
{
    if (cl_slot_kind(k) != CL_SLOT_SAMPLE)
        return 0;
    return (int)(usr_zone[k][0].n * 10u / SL_RATE);
}

int cl_slot_root(int k) { return cl_slot_kind(k) == CL_SLOT_SAMPLE ? usr_zone[k][0].root16 / 16 : -1; }

int cl_slot_loop(int k) { return cl_slot_kind(k) == CL_SLOT_SAMPLE && usr_zone[k][0].looped != 0; }

size_t cl_slot_size(void) { return SL_SIZE; }

size_t cl_slot_save(int k, uint8_t *buf, size_t cap)
{
    if (cl_slot_kind(k) == CL_SLOT_EMPTY || !buf || cap < SL_SIZE)
        return 0;
    pthread_mutex_lock(&ctl_lock);
    memcpy(buf, cl_slots[k], SL_SIZE);
    pthread_mutex_unlock(&ctl_lock);
    return SL_SIZE;
}

int cl_slot_load(int k, const uint8_t *img, size_t len)
{
    uint32_t m;
    if (!cl_ready || k < 0 || k >= SMP_NSLOTS || !img || len < 32u || len > SL_SIZE)
        return -1;
    if (!cl_slots_ok)
        return -3;
    m = rd32(img);
    if (m != SMP_USER_MAGIC && m != WT_USER_MAGIC)
        return -1;
    sl_install((uint32_t)k, img, (uint32_t)len);
    return cl_slot_kind(k) != CL_SLOT_EMPTY ? 0 : -6;   /* (the firmware's own checks: a damaged file is not played) */
}

/* a sample's root note and loop, changed in its image (the header's zone), then read again */
int cl_slot_set(int k, int root, int loop)
{
    smp_user_hdr_t *h;
    uint8_t *img;
    if (cl_slot_kind(k) != CL_SLOT_SAMPLE)
        return -1;
    img = malloc(SL_SIZE);
    if (!img)
        return -5;
    pthread_mutex_lock(&ctl_lock);
    memcpy(img, cl_slots[k], SL_SIZE);
    pthread_mutex_unlock(&ctl_lock);
    h = (smp_user_hdr_t *)img;
    h->zone[0].root16 = (int16_t)(clamp(root, 0, 127) * 16);
    h->zone[0].looped = loop ? (uint8_t)SMP_LOOP_HELD : 0u;
    sl_install((uint32_t)k, img, SL_SIZE);
    free(img);
    return 0;
}

void cl_slot_clear(int k)
{
    if (cl_ready && k >= 0 && k < SMP_NSLOTS)
        sl_install((uint32_t)k, 0, 0);
}

int cl_slot_value(int k, int kind)
{
    if (k < 0 || k >= SMP_NSLOTS)
        return -1;
    if (kind == CL_SLOT_WAVETABLE)
        return (int)WT_NFACTORY + k;
    return k < SMP_USER_SLOTS ? k : (int)SMP_NSETS + k;
}
_Static_assert(CL_SLOTS == SMP_NSLOTS, "clipper_core.h's CL_SLOTS");

/* ---- the macros' measured effect per factory sound (macro_impact.h: `clipper_cli impact`) */
#include "macro_impact.h"
int cl_macro_impact(int e, int p)
{
    int k, at = 0;
    if (e < 0 || e >= (int)NENGINES || p < 0)
        return 2 | 2 << 2;
    for (k = 0; k < e; k++)
        at += cl_presets(k);
    if (p >= cl_presets(e) || at + p >= (int)(sizeof CL_MACRO_IMPACT))
        return 2 | 2 << 2;                         /* (not measured: as if clearly) */
    return CL_MACRO_IMPACT[at + p];
}
