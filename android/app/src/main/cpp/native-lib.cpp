// SPDX-License-Identifier: GPL-3.0-only
// The bridge between Kotlin (ClipperBridge.kt) and the Clipper core (firmware/port/clipper_core.h),
// and the audio stream (Oboe) that plays it.
#include <jni.h>
#include <android/log.h>
#include <oboe/Oboe.h>

#include <atomic>
#include <cstdio>
#include <cstring>
#include <memory>
#include <mutex>
#include <thread>

extern "C" {
#include "clipper_core.h"
}

#define LOG_TAG "Clipper"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

namespace {

// ---- recording: the audio callback copies what it plays into a ring; a writer thread saves it as a WAV (24 bit,
// stereo, 44.1 kHz), so the callback never waits on the file. If the writer falls 3 s behind, frames are dropped
// (counted).
constexpr uint32_t kRingFrames = 1u << 17;
float gRing[kRingFrames * 2];
std::atomic<uint32_t> gRingW{0}, gRingR{0};
std::atomic<bool> gRecording{false};
std::atomic<bool> gRecStop{false};
std::atomic<uint32_t> gRecDropped{0};
std::atomic<uint64_t> gRecFrames{0};
std::thread gRecThread;
FILE *gRecFile = nullptr;
std::mutex gRecLock;                  // starting and stopping

void recordFrames(const float *x, uint32_t n) {
    const uint32_t w = gRingW.load(std::memory_order_relaxed), r = gRingR.load(std::memory_order_acquire);
    const uint32_t room = kRingFrames - (w - r), m = n < room ? n : room;
    for (uint32_t i = 0; i < m; i++) {
        const uint32_t k = (w + i) & (kRingFrames - 1);
        gRing[2 * k] = x[2 * i];
        gRing[2 * k + 1] = x[2 * i + 1];
    }
    gRingW.store(w + m, std::memory_order_release);
    if (m < n) {
        gRecDropped.fetch_add(n - m);
    }
}

void wavHeader(FILE *f, uint32_t frames) {
    const uint32_t data = frames * 6u;
    uint8_t h[44];
    auto put32 = [&](int o, uint32_t v) { h[o] = v; h[o + 1] = v >> 8; h[o + 2] = v >> 16; h[o + 3] = v >> 24; };
    auto put16 = [&](int o, uint32_t v) { h[o] = v; h[o + 1] = v >> 8; };
    memcpy(h, "RIFF", 4);
    put32(4, 36u + data);
    memcpy(h + 8, "WAVEfmt ", 8);
    put32(16, 16);
    put16(20, 1);                     // PCM
    put16(22, 2);
    put32(24, CL_RATE);
    put32(28, CL_RATE * 6u);
    put16(32, 6);
    put16(34, 24);
    memcpy(h + 36, "data", 4);
    put32(40, data);
    fseek(f, 0, SEEK_SET);
    fwrite(h, 1, sizeof h, f);
}

void recWriter() {
    static uint8_t out[4096 * 6];
    for (;;) {
        const uint32_t r = gRingR.load(std::memory_order_relaxed), w = gRingW.load(std::memory_order_acquire);
        if (w == r) {
            if (gRecStop.load()) {
                break;
            }
            std::this_thread::sleep_for(std::chrono::milliseconds(10));
            continue;
        }
        uint32_t n = w - r;
        if (n > 4096) {
            n = 4096;
        }
        for (uint32_t i = 0; i < n; i++) {
            const uint32_t k = (r + i) & (kRingFrames - 1);
            for (int c = 0; c < 2; c++) {
                float v = gRing[2 * k + c];
                v = v > 1.0f ? 1.0f : v < -1.0f ? -1.0f : v;
                const int32_t q = static_cast<int32_t>(v * 8388607.0f);
                uint8_t *p = out + i * 6 + c * 3;
                p[0] = static_cast<uint8_t>(q);
                p[1] = static_cast<uint8_t>(q >> 8);
                p[2] = static_cast<uint8_t>(q >> 16);
            }
        }
        gRingR.store(r + n, std::memory_order_release);
        if (fwrite(out, 6, n, gRecFile) != n) {
            LOGW("recording: write failed (storage full?)");
            break;
        }
        gRecFrames.fetch_add(n);
    }
}

class Callback : public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback {
public:
    oboe::DataCallbackResult onAudioReady(oboe::AudioStream *, void *audioData, int32_t numFrames) override {
        // The stream runs at CL_RATE (44.1 kHz, the FM-1's rate); Oboe converts it to the output's own rate.
        cl_render(static_cast<float *>(audioData), static_cast<uint32_t>(numFrames));
        if (gRecording.load(std::memory_order_acquire)) {
            recordFrames(static_cast<const float *>(audioData), static_cast<uint32_t>(numFrames));
        }
        return oboe::DataCallbackResult::Continue;
    }

    // The stream was lost (headphones or an audio interface unplugged, another output chosen): open a new one.
    void onErrorAfterClose(oboe::AudioStream *, oboe::Result error) override;
};

std::shared_ptr<Callback> gCallback = std::make_shared<Callback>();
std::shared_ptr<oboe::AudioStream> gStream;
std::mutex gStreamLock;               // opening and closing the stream
std::atomic<bool> gWanted{false};     // the app wants sound
std::atomic<int32_t> gDeviceRate{0};  // the output's own rate, for the screen
std::atomic<int32_t> gBurst{0};       // frames per callback, for the screen
std::atomic<bool> gRunning{false};    // a stream is playing (read by the screen without the lock)
std::atomic<int32_t> gDeviceWanted{0}; // the output chosen on the screen (an AudioDeviceInfo id), 0: Android's choice
std::atomic<int32_t> gDeviceId{0};     // the output the stream plays on
bool gInited = false;

bool openStreamOn(int32_t device) {
    oboe::AudioStreamBuilder builder;
    builder.setDirection(oboe::Direction::Output)
            ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
            ->setFormat(oboe::AudioFormat::Float)
            ->setChannelCount(oboe::ChannelCount::Stereo)
            ->setSampleRate(CL_RATE)
            ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
            ->setUsage(oboe::Usage::Media)
            ->setContentType(oboe::ContentType::Music)
            ->setDataCallback(gCallback)
            ->setErrorCallback(gCallback);
    if (device > 0) {
        builder.setDeviceId(device);
    }
    std::shared_ptr<oboe::AudioStream> stream;
    oboe::Result r = builder.openStream(stream);
    if (r != oboe::Result::OK) {
        LOGW("could not open the audio stream: %s", oboe::convertToText(r));
        return false;
    }
    gStream = stream;
    gDeviceRate.store(gStream->getHardwareSampleRate() > 0 ? gStream->getHardwareSampleRate()
                                                             : gStream->getSampleRate());
    gBurst.store(gStream->getFramesPerBurst());
    gDeviceId.store(gStream->getDeviceId());
    // Asks Android to keep the CPU fast enough for the audio callback (where the tablet supports it), rather than
    // running it slowly on a small core to save power.
    gStream->setPerformanceHintEnabled(true);
    cl_audio_running(1);
    r = gStream->requestStart();
    if (r != oboe::Result::OK) {
        LOGW("could not start the audio stream: %s", oboe::convertToText(r));
        gStream->close();
        gStream.reset();
        cl_audio_running(0);
        return false;
    }
    gRunning.store(true);
    LOGI("audio: %d Hz in, %d Hz out, burst %d frames", gStream->getSampleRate(), gDeviceRate.load(),
         gStream->getFramesPerBurst());
    return true;
}

// The chosen output, else (unplugged, refused) Android's own choice.
bool openStream() {
    const int32_t want = gDeviceWanted.load();
    if (want > 0 && openStreamOn(want)) {
        return true;
    }
    return openStreamOn(0);
}

void closeStream() {
    if (gStream) {
        gStream->requestStop();
        gStream->close();
        gStream.reset();
    }
    gRunning.store(false);
    cl_audio_running(0);
}

void Callback::onErrorAfterClose(oboe::AudioStream *, oboe::Result error) {
    LOGW("audio stream lost: %s", oboe::convertToText(error));
    // Reopened on a thread of its own: Oboe's own thread must return first.
    std::thread([] {
        std::lock_guard<std::mutex> lock(gStreamLock);
        gStream.reset();
        gRunning.store(false);
        cl_audio_running(0);
        if (gWanted.load()) {
            openStream();
        }
    }).detach();
}

jstring str(JNIEnv *env, const char *s) { return env->NewStringUTF(s ? s : ""); }

jbyteArray bytes(JNIEnv *env, const uint8_t *p, size_t n) {
    jbyteArray a = env->NewByteArray(static_cast<jsize>(n));
    env->SetByteArrayRegion(a, 0, static_cast<jsize>(n), reinterpret_cast<const jbyte *>(p));
    return a;
}

std::unique_ptr<uint8_t[]> unbytes(JNIEnv *env, jbyteArray data, jsize *n) {
    *n = env->GetArrayLength(data);
    std::unique_ptr<uint8_t[]> buf(new uint8_t[*n > 0 ? *n : 1]);
    env->GetByteArrayRegion(data, 0, *n, reinterpret_cast<jbyte *>(buf.get()));
    return buf;
}

jintArray info(JNIEnv *env, const cl_param_info_t &in) {
    jint v[5] = {in.min, in.max, in.def, in.bipolar, in.enumerated};
    jintArray a = env->NewIntArray(5);
    env->SetIntArrayRegion(a, 0, 5, v);
    return a;
}

}  // namespace

#define JNI(ret, name) extern "C" JNIEXPORT ret JNICALL Java_com_example_clipper_ClipperBridge_##name

// ---- life ----

JNI(void, start)(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(gStreamLock);
    if (!gInited) {
        cl_init(0);
        gInited = true;
    }
    gWanted.store(true);
    if (!gStream) {
        openStream();
    }
}

JNI(void, stop)(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(gStreamLock);
    gWanted.store(false);
    closeStream();
}

JNI(jboolean, isRunning)(JNIEnv *, jobject) { return gRunning.load(); }

JNI(jint, deviceRate)(JNIEnv *, jobject) { return gDeviceRate.load(); }
JNI(jint, deviceId)(JNIEnv *, jobject) { return gRunning.load() ? gDeviceId.load() : 0; }

// The output to play on (an AudioDeviceInfo id; 0: Android's choice). Reopens the stream if it is playing.
JNI(void, setOutput)(JNIEnv *, jobject, jint device) {
    std::lock_guard<std::mutex> lock(gStreamLock);
    if (gDeviceWanted.exchange(device) == device && gStream) {
        return;
    }
    if (gStream) {
        closeStream();
        if (gWanted.load()) {
            openStream();
        }
    }
}
JNI(jint, burst)(JNIEnv *, jobject) { return gBurst.load(); }
JNI(void, tick)(JNIEnv *, jobject) { cl_tick(); }

// ---- MIDI ----

// One message: data1 -1 for a one-byte message (clock, START, STOP), data2 -1 for a two-byte one.
JNI(void, midi)(JNIEnv *, jobject, jint status, jint data1, jint data2) {
    uint8_t m[3] = {static_cast<uint8_t>(status), static_cast<uint8_t>(data1 < 0 ? 0 : data1 & 0x7F),
                    static_cast<uint8_t>(data2 < 0 ? 0 : data2 & 0x7F)};
    cl_midi(m, data1 < 0 ? 1u : (data2 < 0 ? 2u : 3u));
}

// The screen's keyboard: a note to the strips whose channel is KEYS (velocity 0: let go).
JNI(void, keys)(JNIEnv *, jobject, jint strip, jint note, jint velocity) { cl_keys(strip, note, velocity); }
// The SOUND page's keyboard: a note to the strip shown, whatever its channel.
JNI(void, play)(JNIEnv *, jobject, jint strip, jint note, jint velocity) { cl_play(strip, note, velocity); }

JNI(void, allNotesOff)(JNIEnv *, jobject) { cl_all_notes_off(); }
JNI(void, reset)(JNIEnv *, jobject) { cl_reset(); }
JNI(jint, midiActivity)(JNIEnv *, jobject, jint ch) { return static_cast<jint>(cl_midi_activity(ch)); }

// ---- sounds ----

JNI(jint, engines)(JNIEnv *, jobject) { return cl_engines(); }
JNI(jstring, engineName)(JNIEnv *env, jobject, jint e) { return str(env, cl_engine_name(e)); }
JNI(jint, presets)(JNIEnv *, jobject, jint e) { return cl_presets(e); }
JNI(jstring, presetName)(JNIEnv *env, jobject, jint e, jint p) { return str(env, cl_preset_name(e, p)); }
JNI(jint, macroImpact)(JNIEnv *, jobject, jint e, jint p) { return cl_macro_impact(e, p); }
JNI(jint, bankSize)(JNIEnv *, jobject) { return cl_bank_size(); }
JNI(jint, bankEngine)(JNIEnv *, jobject, jint i) { return cl_bank_engine(i); }
JNI(jint, bankPreset)(JNIEnv *, jobject, jint i) { return cl_bank_preset(i); }
JNI(jstring, bankKind)(JNIEnv *env, jobject, jint i) { return str(env, cl_bank_kind(i)); }
JNI(jint, engine)(JNIEnv *, jobject, jint s) { return cl_engine(s); }
JNI(jint, preset)(JNIEnv *, jobject, jint s) { return cl_preset(s); }
JNI(void, setEngine)(JNIEnv *, jobject, jint s, jint e) { cl_set_engine(s, e); }
JNI(void, setPreset)(JNIEnv *, jobject, jint s, jint p) { cl_set_preset(s, p); }
JNI(void, setSound)(JNIEnv *, jobject, jint s, jint e, jint p) { cl_set_sound(s, e, p); }
JNI(void, engineReset)(JNIEnv *, jobject, jint s) { cl_engine_reset(s); }
JNI(void, stripReset)(JNIEnv *, jobject, jint s) { cl_strip_reset(s); }
JNI(jboolean, modDestOk)(JNIEnv *, jobject, jint s, jint v) { return cl_mod_dest_ok(s, v) ? JNI_TRUE : JNI_FALSE; }

// ---- a strip's MIDI ----

JNI(jint, channel)(JNIEnv *, jobject, jint s) { return cl_channel(s); }
JNI(void, setChannel)(JNIEnv *, jobject, jint s, jint ch) { cl_set_channel(s, ch); }
JNI(jint, octave)(JNIEnv *, jobject, jint s) { return cl_octave(s); }
JNI(void, setOctave)(JNIEnv *, jobject, jint s, jint o) { cl_set_octave(s, o); }

// ---- a strip's parameters ----

JNI(jint, paramCount)(JNIEnv *, jobject) { return cl_param_count(); }
JNI(jstring, paramKey)(JNIEnv *env, jobject, jint i) { return str(env, cl_param_key(i)); }

JNI(jint, paramFind)(JNIEnv *env, jobject, jstring key) {
    const char *k = env->GetStringUTFChars(key, nullptr);
    int i = cl_param_find(k);
    env->ReleaseStringUTFChars(key, k);
    return i;
}

JNI(jintArray, paramInfo)(JNIEnv *env, jobject, jint s, jint i) {
    cl_param_info_t in{};
    cl_param_info(s, i, &in);
    return info(env, in);
}

JNI(jstring, paramLabel)(JNIEnv *env, jobject, jint s, jint i) { return str(env, cl_param_label(s, i)); }
JNI(jstring, paramText)(JNIEnv *env, jobject, jint s, jint i, jint v) { return str(env, cl_param_text(s, i, v)); }
JNI(jint, get)(JNIEnv *, jobject, jint s, jint i) { return cl_get(s, i); }
JNI(void, set)(JNIEnv *, jobject, jint s, jint i, jint v) { cl_set(s, i, v); }
JNI(jint, paramCc)(JNIEnv *, jobject, jint i) { return cl_param_cc(i); }

// ---- master ----

JNI(jint, masterCount)(JNIEnv *, jobject) { return cl_master_count(); }
JNI(jstring, masterKey)(JNIEnv *env, jobject, jint i) { return str(env, cl_master_key(i)); }

JNI(jint, masterFind)(JNIEnv *env, jobject, jstring key) {
    const char *k = env->GetStringUTFChars(key, nullptr);
    int i = cl_master_find(k);
    env->ReleaseStringUTFChars(key, k);
    return i;
}

JNI(jintArray, masterInfo)(JNIEnv *env, jobject, jint i) {
    cl_param_info_t in{};
    cl_master_info(i, &in);
    return info(env, in);
}

JNI(jstring, masterLabel)(JNIEnv *env, jobject, jint i) { return str(env, cl_master_label(i)); }
JNI(jstring, masterText)(JNIEnv *env, jobject, jint i, jint v) { return str(env, cl_master_text(i, v)); }
JNI(jint, masterGet)(JNIEnv *, jobject, jint i) { return cl_master_get(i); }
JNI(void, masterSet)(JNIEnv *, jobject, jint i, jint v) { cl_master_set(i, v); }

// ---- what the screen follows ----

JNI(jint, changes)(JNIEnv *, jobject, jint s) { return static_cast<jint>(cl_changes(s)); }
JNI(jint, masterChanges)(JNIEnv *, jobject) { return static_cast<jint>(cl_master_changes()); }
JNI(jint, meter)(JNIEnv *, jobject, jint s) { return cl_meter(s); }
JNI(jint, voices)(JNIEnv *, jobject, jint s) { return cl_voices(s); }
JNI(jint, load)(JNIEnv *, jobject) { return cl_load(); }
JNI(jint, loadPeak)(JNIEnv *, jobject) { return cl_load_peak(); }
JNI(jint, shed)(JNIEnv *, jobject) { return static_cast<jint>(cl_shed()); }

// ---- recording ----

// Starts recording what plays into a new WAV file at path. False: it could not be opened, or already recording.
JNI(jboolean, recStart)(JNIEnv *env, jobject, jstring path) {
    std::lock_guard<std::mutex> lock(gRecLock);
    if (gRecFile) {
        return false;
    }
    const char *p = env->GetStringUTFChars(path, nullptr);
    gRecFile = fopen(p, "wb");
    env->ReleaseStringUTFChars(path, p);
    if (!gRecFile) {
        return false;
    }
    wavHeader(gRecFile, 0);
    gRingR.store(0);
    gRingW.store(0);
    gRecFrames.store(0);
    gRecDropped.store(0);
    gRecStop.store(false);
    gRecThread = std::thread(recWriter);
    gRecording.store(true, std::memory_order_release);
    return true;
}

// Stops, completes the file; returns the frames written (-1: not recording).
JNI(jlong, recStop)(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(gRecLock);
    if (!gRecFile) {
        return -1;
    }
    gRecording.store(false, std::memory_order_release);
    gRecStop.store(true);
    gRecThread.join();
    const uint64_t frames = gRecFrames.load();
    wavHeader(gRecFile, static_cast<uint32_t>(frames));
    fclose(gRecFile);
    gRecFile = nullptr;
    if (gRecDropped.load()) {
        LOGW("recording: %u frames dropped", gRecDropped.load());
    }
    return static_cast<jlong>(frames);
}

JNI(jboolean, recording)(JNIEnv *, jobject) { return gRecording.load(); }
JNI(jlong, recFrames)(JNIEnv *, jobject) { return static_cast<jlong>(gRecFrames.load()); }
JNI(jint, recDropped)(JNIEnv *, jobject) { return static_cast<jint>(gRecDropped.load()); }

// ---- user slots ----

JNI(jint, slotImport)(JNIEnv *env, jobject, jint k, jbyteArray data, jstring name, jint kind, jboolean loop) {
    if (!data) {
        return -1;
    }
    jsize n;
    auto buf = unbytes(env, data, &n);
    const char *nm = env->GetStringUTFChars(name, nullptr);
    const int r = cl_slot_import(k, buf.get(), static_cast<size_t>(n), nm, kind, loop ? 1 : 0);
    env->ReleaseStringUTFChars(name, nm);
    return r;
}
JNI(jint, slotKind)(JNIEnv *, jobject, jint k) { return cl_slot_kind(k); }
JNI(jstring, slotName)(JNIEnv *env, jobject, jint k) { return str(env, cl_slot_name(k)); }
JNI(jint, slotSecondsX10)(JNIEnv *, jobject, jint k) { return cl_slot_seconds_x10(k); }
JNI(jboolean, slotLoop)(JNIEnv *, jobject, jint k) { return cl_slot_loop(k) != 0; }
JNI(jint, slotRoot)(JNIEnv *, jobject, jint k) { return cl_slot_root(k); }
JNI(jint, slotSet)(JNIEnv *, jobject, jint k, jint root, jboolean loop) { return cl_slot_set(k, root, loop ? 1 : 0); }
JNI(void, slotClear)(JNIEnv *, jobject, jint k) { cl_slot_clear(k); }
JNI(jint, slotValue)(JNIEnv *, jobject, jint k, jint kind) { return cl_slot_value(k, kind); }
JNI(jbyteArray, slotSave)(JNIEnv *env, jobject, jint k) {
    size_t n = cl_slot_size();
    std::unique_ptr<uint8_t[]> buf(new uint8_t[n]);
    size_t got = cl_slot_save(k, buf.get(), n);
    return got ? bytes(env, buf.get(), got) : nullptr;
}
JNI(jint, slotLoad)(JNIEnv *env, jobject, jint k, jbyteArray data) {
    if (!data) {
        return -1;
    }
    jsize n;
    auto buf = unbytes(env, data, &n);
    return cl_slot_load(k, buf.get(), static_cast<size_t>(n));
}

// ---- state ----

JNI(jbyteArray, saveState)(JNIEnv *env, jobject) {
    size_t n = cl_state_size();
    std::unique_ptr<uint8_t[]> buf(new uint8_t[n]);
    size_t got = cl_state_save(buf.get(), n);
    return got ? bytes(env, buf.get(), got) : nullptr;
}

JNI(jboolean, loadState)(JNIEnv *env, jobject, jbyteArray data) {
    if (!data) {
        return false;
    }
    jsize n;
    auto buf = unbytes(env, data, &n);
    return cl_state_load(buf.get(), static_cast<size_t>(n)) == 0;
}

JNI(jbyteArray, stripPatchSave)(JNIEnv *env, jobject, jint s) {
    size_t n = cl_strip_patch_size();
    std::unique_ptr<uint8_t[]> buf(new uint8_t[n]);
    size_t got = cl_strip_patch_save(s, buf.get(), n);
    return got ? bytes(env, buf.get(), got) : nullptr;
}

JNI(jboolean, stripPatchLoad)(JNIEnv *env, jobject, jint s, jbyteArray data) {
    if (!data) {
        return false;
    }
    jsize n;
    auto buf = unbytes(env, data, &n);
    return cl_strip_patch_load(s, buf.get(), static_cast<size_t>(n)) == 0;
}
