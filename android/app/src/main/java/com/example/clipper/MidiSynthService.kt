// SPDX-License-Identifier: GPL-3.0-only
// MidiSynthService.kt
// The synth as a MIDI device other apps (MidiSeq) can play: "Clipper Synth". Each strip listens on its own channel
// (strips 1-4 on channels 1-4 at first).
package com.example.clipper

import android.media.midi.MidiDeviceService
import android.media.midi.MidiReceiver

class MidiSynthService : MidiDeviceService() {

    private val receiver = object : MidiReceiver() {
        private val parser = MidiParser { status, data1, data2 -> MidiMonitor.receive("app", status, data1, data2) }

        override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
            parser.feedAll(msg, offset, count)
        }
    }

    override fun onCreate() {
        super.onCreate()
        Engine.acquire(this)
    }

    override fun onDestroy() {
        Engine.post { ClipperBridge.allNotesOff() }
        Engine.release(this)
        super.onDestroy()
    }

    override fun onGetInputPortReceivers(): Array<MidiReceiver> = arrayOf(receiver)
}
