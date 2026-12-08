// SPDX-License-Identifier: GPL-3.0-only
// Keyboard.kt
// The keyboard under the strips on page 1: two rows of pads, C3-B3 below and C4-B4 above (C4 = MIDI 60), after
// MidiSeq's; nothing else. It plays the strips whose channel is KEYS (one or several: a layer), not MIDI; each
// strip's own OCT moves it. Several pads at once (chords). The velocity is set on MASTER · MONITOR (KeyVelocity).
// On the SOUND page the same keyboard plays the strip shown instead, whatever its channel (play: where notes go).
package com.example.clipper

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.widget.LinearLayout
import android.widget.TextView

// How hard the pads play (1-127), kept between runs. Set on the MASTER panel.
object KeyVelocity {
    const val DEFAULT = 100
    var value = DEFAULT
        private set
    private var prefs: SharedPreferences? = null

    fun load(context: Context) {
        prefs = context.applicationContext.getSharedPreferences("keys", Context.MODE_PRIVATE)
        value = prefs?.getInt("velocity", DEFAULT)?.coerceIn(1, 127) ?: DEFAULT
    }

    fun set(v: Int) {
        value = v.coerceIn(1, 127)
        prefs?.edit()?.putInt("velocity", value)?.apply()
    }

    // As a parameter, for a ParamControl.
    fun state() = ParamState(1, 127, DEFAULT, false, "KEYS VELOCITY", value, "$value", null)
}

@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class Keyboard(
    context: Context,
    private val play: (Int, Int) -> Unit = { n, v -> ClipperBridge.keys(n, v) },   // (note, velocity; 0: off)
) : LinearLayout(context) {
    private val names = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    private val base = 48                                  // the lower row's C (C3)
    private val pads = ArrayList<TextView>()               // lower row first: pads[row * 12 + key]
    private val playing = BooleanArray(24)

    init {
        orientation = VERTICAL
        for (i in 0 until 24) pads.add(pad(i))
        for (row in 1 downTo 0) {
            val line = LinearLayout(context).apply { orientation = HORIZONTAL }
            for (k in 0 until 12) {
                line.addView(pads[row * 12 + k], LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                    setMargins(context.dp(2), context.dp(2), context.dp(2), context.dp(2))
                })
            }
            addView(line, LayoutParams(LayoutParams.MATCH_PARENT, context.dp(60)))
        }
    }

    private fun pad(i: Int): TextView = TextView(context).apply {
        textSize = 15f
        typeface = if (i % 12 == 0) FONT_BOLD else FONT
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        text = if (i % 12 == 0) "C${(base + i) / 12 - 1}" else names[i % 12]
        background = rounded(padColour(i, false), context.dp(4).toFloat())
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { press(i); v.isPressed = true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { release(i); v.isPressed = false }
            }
            true
        }
    }

    private fun padColour(i: Int, down: Boolean) = when {
        down -> STRIP_COLOURS[0]
        i % 12 == 0 -> 0xFF24456A.toInt()                // the Cs, a little lighter
        else -> CONTROL
    }

    private fun press(i: Int) {
        if (playing[i]) play(base + i, 0)
        playing[i] = true
        play(base + i, KeyVelocity.value)
        pads[i].background = rounded(padColour(i, true), context.dp(4).toFloat())
    }

    private fun release(i: Int) {
        if (playing[i]) play(base + i, 0)
        playing[i] = false
        pads[i].background = rounded(padColour(i, false), context.dp(4).toFloat())
    }

    // Everything held let go (the page is left, the app goes to the background).
    fun releaseAll() {
        for (i in 0 until 24) if (playing[i]) release(i)
    }
}
