// SPDX-License-Identifier: GPL-3.0-only
// MidiParser.kt (after Mutables' MidiParser)
// Turns a stream of raw MIDI bytes into complete messages.
// Handles running status, real-time bytes (passed on: MIDI clock, START, CONTINUE, STOP set Clipper's tempo and
// arpeggiators) and SysEx (skipped).
package com.example.clipper

// onMessage: data1 is -1 for a one-byte message, data2 -1 for a two-byte one.
class MidiParser(private val onMessage: (status: Int, data1: Int, data2: Int) -> Unit) {

    private var runningStatus = 0
    private var dataIndex = 0
    private var firstData = 0
    private var inSysex = false

    fun feedAll(bytes: ByteArray, offset: Int, count: Int) {
        for (i in offset until offset + count) {
            feed(bytes[i].toInt() and 0xFF)
        }
    }

    private fun feed(b: Int) {
        if (b >= 0xF8) {
            // Real-time: may come between any two bytes, and leaves running status as it was.
            if (b == 0xF8 || b == 0xFA || b == 0xFB || b == 0xFC) {
                onMessage(b, -1, -1)
            }
            return
        }
        if (inSysex) {
            if (b == 0xF7) inSysex = false
            return
        }
        if (b == 0xF0) {
            inSysex = true
            runningStatus = 0
            return
        }
        if (b >= 0xF1) {
            runningStatus = 0 // other system messages: ignore
            return
        }
        if (b >= 0x80) {
            runningStatus = b
            dataIndex = 0
            return
        }
        if (runningStatus == 0) {
            return
        }

        val kind = runningStatus and 0xF0
        if (kind == 0xC0 || kind == 0xD0) {
            onMessage(runningStatus, b, -1) // one data byte
            return
        }

        if (dataIndex == 0) {
            firstData = b
            dataIndex = 1
        } else {
            onMessage(runningStatus, firstData, b)
            dataIndex = 0
        }
    }
}
