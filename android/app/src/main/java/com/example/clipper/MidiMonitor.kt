// SPDX-License-Identifier: GPL-3.0-only
// MidiMonitor.kt
// What MIDI has arrived, for the screen: the last message (clock left out: it comes 24 times a beat).
package com.example.clipper

object MidiMonitor {
    @Volatile
    var last: String = "nothing yet"
        private set

    // Passes the message on to the synth, and notes it.
    fun receive(source: String, status: Int, data1: Int, data2: Int) {
        ClipperBridge.midi(status, data1, data2)
        if (status == 0xF8) {
            return
        }
        val ch = (status and 0x0F) + 1
        last = when {
            status == 0xFA -> "START"
            status == 0xFB -> "CONTINUE"
            status == 0xFC -> "STOP"
            else -> when (status and 0xF0) {
                0x90 -> if (data2 > 0) "ch $ch note $data1 vel $data2" else "ch $ch note off $data1"
                0x80 -> "ch $ch note off $data1"
                0xB0 -> "ch $ch CC $data1 = $data2"
                0xC0 -> "ch $ch program ${data1 + 1}"
                0xD0 -> "ch $ch pressure $data1"
                0xE0 -> "ch $ch pitch bend"
                else -> "ch $ch"
            }
        } + " ($source)"
    }
}
