// SPDX-License-Identifier: GPL-3.0-only
// Keyboard.kt
// The keyboard under the strips on page 1: two rows of pads, C3-B3 below and C4-B4 above (C4 = MIDI 60), after
// MidiSeq's; nothing else. On STRIPS it plays the chosen (outlined) strip alone, if its channel is KEYS; otherwise
// the pads are dimmed and play nothing (`active`). A pad let go reaches every strip on KEYS, so a pad held while
// another strip is chosen never sticks; notes another strip holds (its HOLD) sound on. Each strip's own OCT moves
// it. Several pads at once (chords); a held pad lights in the colour of the strip it plays (`colour`). The velocity
// is set on MASTER · MONITOR (KeyVelocity). On the SOUND page the same keyboard plays the strip shown instead,
// whatever its channel (play: where notes go).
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
    private val play: (Int, Int) -> Unit,                 // (note, velocity; 0: off)
) : LinearLayout(context) {
    private val names = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    private val base = 48                                  // the lower row's C (C3)
    private val pads = ArrayList<TextView>()               // lower row first: pads[row * 12 + key]
    private val playing = BooleanArray(24)
    private val padDown = IntArray(24)                     // the colour each held pad lit in (its strip's)

    // The colour a pad pressed now lights in: the strip it plays.
    var colour: Int = STRIP_COLOURS[0]

    // False: the pads are dimmed and a press plays nothing (the chosen strip is not on KEYS). Pads held go on
    // until let go.
    var active: Boolean = true
        set(v) {
            field = v
            alpha = if (v) 1f else 0.4f
        }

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
        background = rounded(padColour(i, false, 0), context.dp(4).toFloat())
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { press(i); v.isPressed = true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { release(i); v.isPressed = false }
            }
            true
        }
    }

    private fun padColour(i: Int, down: Boolean, lit: Int) = when {
        down -> lit
        i % 12 == 0 -> 0xFF24456A.toInt()                // the Cs, a little lighter
        else -> CONTROL
    }

    private fun press(i: Int) {
        if (!active) { release(i); return }
        if (playing[i]) play(base + i, 0)
        playing[i] = true
        padDown[i] = colour
        play(base + i, KeyVelocity.value)
        pads[i].background = rounded(padColour(i, true, padDown[i]), context.dp(4).toFloat())
    }

    private fun release(i: Int) {
        if (playing[i]) play(base + i, 0)
        playing[i] = false
        pads[i].background = rounded(padColour(i, false, 0), context.dp(4).toFloat())
    }

    // Everything held let go (the page is left, the app goes to the background).
    fun releaseAll() {
        for (i in 0 until 24) if (playing[i]) release(i)
    }
}
