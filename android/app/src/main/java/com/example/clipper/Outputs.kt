// SPDX-License-Identifier: GPL-3.0-only
// Outputs.kt
// The audio outputs the tablet has now (speaker, headphones, a USB audio interface, Bluetooth, HDMI), the one chosen
// on the screen, and keeping that choice. A choice is kept by type and name (Android renumbers devices when they are
// plugged in again); when the chosen output is not there, Android chooses (as it does with AUTOMATIC).
package com.example.clipper

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper

class Outputs(context: Context, private val onChange: () -> Unit) {
    data class Output(val id: Int, val name: String, val key: String)

    private val app = context.applicationContext
    private val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val prefs = app.getSharedPreferences("output", Context.MODE_PRIVATE)
    private val handler = Handler(Looper.getMainLooper())

    var list: List<Output> = emptyList()
        private set

    // The chosen output's key ("" automatic).
    var chosenKey: String = prefs.getString("key", "") ?: ""
        private set

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = refresh()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = refresh()
    }

    fun start() {
        audio.registerAudioDeviceCallback(callback, handler)
        refresh()
    }

    fun stop() {
        audio.unregisterAudioDeviceCallback(callback)
    }

    // AUTOMATIC (key "") or one of the list.
    fun choose(key: String) {
        chosenKey = key
        prefs.edit().putString("key", key).apply()
        route()
        onChange()
    }

    private fun refresh() {
        list = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .filter { it.isSink && typeName(it.type) != null }
            .map { d ->
                val t = typeName(d.type)!!
                val product = d.productName?.toString()?.trim().orEmpty()
                val name = if (product.isEmpty() || d.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) t else "$product ($t)"
                Output(d.id, name, "${d.type}:$product")
            }
            .distinctBy { it.key }
        route()
        onChange()
    }

    // Tells the synth which output to play on: the chosen one if it is there, else Android's choice.
    private fun route() {
        val id = list.firstOrNull { it.key == chosenKey && chosenKey.isNotEmpty() }?.id ?: 0
        Engine.post { ClipperBridge.setOutput(id) }
    }

    private fun typeName(type: Int): String? = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "SPEAKER"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "HEADPHONES"
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "BLUETOOTH"
        AudioDeviceInfo.TYPE_HDMI -> "HDMI"
        AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL -> "LINE"
        AudioDeviceInfo.TYPE_DOCK -> "DOCK"
        else -> null
    }
}
