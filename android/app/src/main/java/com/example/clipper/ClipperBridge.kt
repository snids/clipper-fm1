// SPDX-License-Identifier: GPL-3.0-only
// ClipperBridge.kt
// The calls into the Clipper core (native-lib.cpp, firmware/port/clipper_core.h).
//
// Threads: the calls marked "control" take the core's control lock and can take tens of milliseconds (a new sound):
// make them on the control thread only (Engine.post). The others never wait and may be called from any thread.
package com.example.clipper

object ClipperBridge {
    const val STRIPS = 4
    const val KEYS = 17                                      // a strip's channel: the screen's keyboard
    const val RATE = 44100

    init {
        System.loadLibrary("clipper")
    }

    // ---- life. start() inits the core once and opens the audio stream if it is closed.
    external fun start()                                     // control
    external fun stop()                                      // control
    external fun isRunning(): Boolean
    external fun deviceRate(): Int
    external fun deviceId(): Int                             // the output playing (AudioDeviceInfo id), 0 none
    external fun setOutput(device: Int)                      // control: the output to play on, 0 Android's choice
    external fun burst(): Int
    external fun tick()                                      // control, every 10 ms: wavetables, program changes

    // ---- MIDI in: one complete message. data1 -1: a one-byte message (clock, START, STOP); data2 -1: two bytes.
    external fun midi(status: Int, data1: Int, data2: Int)
    external fun allNotesOff()                               // control
    external fun reset()                                     // control: everything as at the start (INITIALIZE)
    external fun midiActivity(channel: Int): Int             // messages seen on a channel (0-15; 16: the keys) since start
    // any thread: the screen's keyboard. A note-on plays `strip` alone, if its channel is KEYS; a note-off (velocity 0)
    // goes to every strip on KEYS (a pad let go after another strip is chosen does not stick)
    external fun keys(strip: Int, note: Int, velocity: Int)
    external fun play(strip: Int, note: Int, velocity: Int)  // any thread: a note to one strip, whatever its channel (SOUND page)

    // ---- sounds (the names and the bank never change: read them once)
    external fun engines(): Int
    external fun engineName(engine: Int): String
    external fun presets(engine: Int): Int
    external fun presetName(engine: Int, preset: Int): String
    external fun macroImpact(engine: Int, preset: Int): Int   // BRITE (bits 0-1), TIMBR (2-3): 0 none, 1 a little, 2 clearly
    external fun bankSize(): Int                             // every factory sound, grouped by kind
    external fun bankEngine(i: Int): Int
    external fun bankPreset(i: Int): Int
    external fun bankKind(i: Int): String
    external fun engine(strip: Int): Int
    external fun preset(strip: Int): Int
    external fun setEngine(strip: Int, engine: Int)          // control: the engine's first sound
    external fun setPreset(strip: Int, preset: Int)          // control: a sound of the strip's engine
    external fun setSound(strip: Int, engine: Int, preset: Int)   // control: macros, drive, sends, insert mix stay
    external fun engineReset(strip: Int)                    // control: E0-E7 back to the sound's own values
    external fun modDestOk(strip: Int, v: Int): Boolean      // matrix destination v acts on the strip's engine
    external fun stripReset(strip: Int)                     // control: RST, the strip faders as the sound sets them (not the level)

    // ---- a strip's MIDI
    external fun channel(strip: Int): Int                    // 1-16, 0 off
    external fun setChannel(strip: Int, channel: Int)        // control
    external fun octave(strip: Int): Int                     // -3 .. 3
    external fun setOctave(strip: Int, octave: Int)          // control

    // ---- a strip's parameters, by index into the core's list (find the index once by key: "LEVEL", "E0" ...)
    external fun paramCount(): Int
    external fun paramKey(i: Int): String
    external fun paramFind(key: String): Int                 // -1 none
    external fun paramInfo(strip: Int, i: Int): IntArray     // control: min, max, default, bipolar, enumerated
    external fun paramLabel(strip: Int, i: Int): String      // control
    external fun paramText(strip: Int, i: Int, value: Int): String   // control
    external fun get(strip: Int, i: Int): Int
    external fun set(strip: Int, i: Int, value: Int)         // control
    external fun paramCc(i: Int): Int                        // -1 none

    // ---- master
    external fun masterCount(): Int
    external fun masterKey(i: Int): String
    external fun masterFind(key: String): Int
    external fun masterInfo(i: Int): IntArray                // min, max, default, bipolar, enumerated
    external fun masterLabel(i: Int): String
    external fun masterText(i: Int, value: Int): String      // control
    external fun masterGet(i: Int): Int
    external fun masterSet(i: Int, value: Int)               // control

    // ---- what the screen follows
    external fun changes(strip: Int): Int                    // counters: re-read a strip when its count moves
    external fun masterChanges(): Int
    external fun meter(strip: Int): Int                      // peak since the last call, 0 .. 32767
    external fun voices(strip: Int): Int
    external fun load(): Int                                 // render load, % of real time (smoothed)
    external fun loadPeak(): Int                             // worst recent, % (decays)
    external fun shed(): Int                                 // voices given up for load, since start

    // ---- state (control)
    external fun saveState(): ByteArray?
    external fun loadState(data: ByteArray): Boolean
    external fun stripPatchSave(strip: Int): ByteArray?
    external fun stripPatchLoad(strip: Int, data: ByteArray): Boolean   // keeps the strip's channel, octave, mute

    // ---- the user slots USR1-6 (0-5) (control): a WAV as a sample (SAMPLE SET / GRAIN SRC) or a wavetable (WAVE)
    // import: 0 done, 1 shortened to fit, -1 not a WAV it reads, -2 not a wavetable, -3 slots unusable, -4 too short,
    // -5 out of memory, -6 refused
    external fun slotImport(slot: Int, wav: ByteArray, name: String, kind: Int, loop: Boolean): Int
    external fun slotKind(slot: Int): Int                    // SLOT_EMPTY, SLOT_SAMPLE, SLOT_WAVETABLE
    external fun slotName(slot: Int): String
    external fun slotSecondsX10(slot: Int): Int
    external fun slotLoop(slot: Int): Boolean
    external fun slotRoot(slot: Int): Int                    // a sample's root note (C4 = 60)
    external fun slotSet(slot: Int, root: Int, loop: Boolean): Int
    external fun slotClear(slot: Int)
    external fun slotValue(slot: Int, kind: Int): Int          // the SET / SRC (SAMPLE) or TABL (WAVETABLE) value playing it
    external fun slotSave(slot: Int): ByteArray?             // the slot's image, to keep in a file (null: empty)
    external fun slotLoad(slot: Int, image: ByteArray): Int
    const val SLOT_EMPTY = 0
    const val SLOT_SAMPLE = 1
    const val SLOT_WAVETABLE = 2

    // ---- recording what plays (any thread): a 24-bit stereo WAV at 44.1 kHz
    external fun recStart(path: String): Boolean
    external fun recStop(): Long                             // frames written, -1 not recording
    external fun recording(): Boolean
    external fun recFrames(): Long
    external fun recDropped(): Int

    // An info array, by name.
    const val INFO_MIN = 0
    const val INFO_MAX = 1
    const val INFO_DEF = 2
    const val INFO_BIPOLAR = 3
    const val INFO_ENUM = 4
}
