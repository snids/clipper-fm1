// SPDX-License-Identifier: GPL-3.0-only
// MidiInputManager.kt (after Mutables' MidiInputManager)
// Opens external MIDI controllers (USB or Bluetooth) and sends everything they play to the synth.
// The synth sorts it by channel: each strip listens on its own.
package com.example.clipper

import android.content.Context
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiManager
import android.media.midi.MidiReceiver
import android.os.Handler
import android.os.Looper
import android.util.Log

class MidiInputManager(context: Context) {

    private val midiManager = context.getSystemService(Context.MIDI_SERVICE) as MidiManager
    private val handler = Handler(Looper.getMainLooper())
    private val openDevices = HashMap<Int, MidiDevice>()

    // Names of the controllers connected now, for the screen.
    val connected: List<String>
        get() = openDevices.values.map { it.info.properties.getString(MidiDeviceInfo.PROPERTY_NAME) ?: "MIDI device" }

    private val deviceCallback = object : MidiManager.DeviceCallback() {
        override fun onDeviceAdded(info: MidiDeviceInfo) {
            openInput(info)
        }

        override fun onDeviceRemoved(info: MidiDeviceInfo) {
            closeInput(info)
        }
    }

    @Suppress("DEPRECATION")
    fun start() {
        midiManager.registerDeviceCallback(deviceCallback, handler)
        for (info in midiManager.devices) {
            openInput(info)
        }
    }

    fun stop() {
        midiManager.unregisterDeviceCallback(deviceCallback)
        for (device in openDevices.values) {
            device.close()
        }
        openDevices.clear()
    }

    private fun openInput(info: MidiDeviceInfo) {
        // Devices with no outputs are not controllers (for example our own synth device, or MidiSeq's
        // connection to it), so skip them.
        if (info.outputPortCount == 0 || openDevices.containsKey(info.id)) {
            return
        }
        val name = info.properties.getString(MidiDeviceInfo.PROPERTY_NAME) ?: "MIDI device"
        midiManager.openDevice(
            info,
            MidiManager.OnDeviceOpenedListener { device ->
                if (device == null) {
                    Log.w(TAG, "Could not open $name")
                    return@OnDeviceOpenedListener
                }
                openDevices[info.id] = device
                for (port in 0 until info.outputPortCount) {
                    device.openOutputPort(port)?.connect(createReceiver())
                }
                Log.i(TAG, "Connected to $name")
            },
            handler
        )
    }

    private fun closeInput(info: MidiDeviceInfo) {
        openDevices.remove(info.id)?.close()
    }

    private fun createReceiver(): MidiReceiver {
        return object : MidiReceiver() {
            private val parser = MidiParser { status, data1, data2 -> MidiMonitor.receive("controller", status, data1, data2) }

            override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
                parser.feedAll(msg, offset, count)
            }
        }
    }

    companion object {
        private const val TAG = "MidiInput"
    }
}
