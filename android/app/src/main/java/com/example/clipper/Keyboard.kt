// SPDX-License-Identifier: GPL-3.0-only
// Keyboard.kt
// The keyboard under the strips on page 1: two rows of pads, an octave each (the upper octave on top), after
// MidiSeq's. It plays the strips whose channel is KEYS (one or several: a layer), not MIDI. Several pads at once
// (chords); a pad lets go of the note it started, even if the octave changes while it is held.
package com.example.clipper

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class Keyboard(context: Context) : LinearLayout(context) {
    private val names = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    private var base = 48                                  // the lower row's C (MIDI note; C3, with C4 = 60)
    private var velocity = 100
    private val range = context.text("", 15f, Color.WHITE, bold = true).apply { gravity = Gravity.CENTER }
    private val dots = context.text("", 12f, TEXT_DIM)
    private val velocityText = context.text("", 15f, Color.WHITE, bold = true).apply { gravity = Gravity.CENTER }
    private val status = context.text("", 13f, TEXT_DIM)
    private val pads = ArrayList<TextView>()               // lower row first: pads[row * 12 + key]
    private val playing = IntArray(24) { -1 }              // the note each pad is holding

    init {
        orientation = VERTICAL
        background = rounded(PANEL, context.dp(6).toFloat())
        setPadding(context.dp(8), context.dp(6), context.dp(8), context.dp(8))

        val head = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(context.text("KEYS", 13f, Color.WHITE, bold = true).apply { setPadding(0, 0, context.dp(12), 0) })
        head.addView(context.text("OCTAVE", 11f, TEXT_DIM).apply { setPadding(0, 0, context.dp(4), 0) })
        head.addView(context.button("−", 15f) { shift(-12) })
        head.addView(range, LayoutParams(context.dp(76), LayoutParams.WRAP_CONTENT))
        head.addView(context.button("+", 15f) { shift(12) })
        head.addView(dots.apply { setPadding(context.dp(8), 0, context.dp(16), 0) })
        head.addView(context.text("VELOCITY", 11f, TEXT_DIM).apply { setPadding(0, 0, context.dp(4), 0) })
        head.addView(context.button("−", 15f) { setVelocity(velocity - 10) })
        head.addView(velocityText, LayoutParams(context.dp(44), LayoutParams.WRAP_CONTENT))
        head.addView(context.button("+", 15f) { setVelocity(velocity + 10) })
        head.addView(status.apply { setPadding(context.dp(16), 0, 0, 0) }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(head, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(6) })

        for (i in 0 until 24) pads.add(pad(i))
        for (row in 1 downTo 0) {
            val line = LinearLayout(context).apply { orientation = HORIZONTAL }
            for (k in 0 until 12) {
                line.addView(pads[row * 12 + k], LayoutParams(0, context.dp(44), 1f).apply {
                    setMargins(context.dp(2), context.dp(2), context.dp(2), context.dp(2))
                })
            }
            addView(line, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        showRange()
        setVelocity(velocity)
        showStrips(IntArray(0))
    }

    private fun pad(i: Int): TextView = TextView(context).apply {
        textSize = 14f
        typeface = if (i % 12 == 0) FONT_BOLD else FONT
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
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
        if (playing[i] >= 0) ClipperBridge.keys(playing[i], 0)
        val note = base + i
        if (note > 127) return
        playing[i] = note
        ClipperBridge.keys(note, velocity)
        pads[i].background = rounded(padColour(i, true), context.dp(4).toFloat())
    }

    private fun release(i: Int) {
        if (playing[i] >= 0) ClipperBridge.keys(playing[i], 0)
        playing[i] = -1
        pads[i].background = rounded(padColour(i, false), context.dp(4).toFloat())
    }

    private fun shift(d: Int) {
        base = (base + d).coerceIn(0, 96)               // C-1 .. C7 for the lower row (its upper row up to B8)
        showRange()
    }

    private fun setVelocity(v: Int) {
        velocity = v.coerceIn(10, 127)
        velocityText.text = "$velocity"
    }

    private fun noteName(n: Int) = "${names[n % 12]}${n / 12 - 1}"

    private fun showRange() {
        range.text = "${noteName(base)}–${noteName(base + 23)}"
        pads.forEachIndexed { i, p -> p.text = if (i % 12 == 0) noteName(base + i) else names[i % 12] }
        val o = base / 12                                  // 0..8
        dots.text = (0..8).joinToString(" ") { if (it == o || it == o + 1) "●" else "·" }
    }

    // The strips on KEYS (their numbers from 0), shown after the controls.
    fun showStrips(strips: IntArray) {
        status.text = if (strips.isEmpty()) "no strip on KEYS: choose KEYS in a strip's channel menu"
        else "plays strip" + (if (strips.size > 1) "s " else " ") + strips.joinToString(", ") { "${it + 1}" }
    }

    // Everything held let go (the page is left, the app goes to the background).
    fun releaseAll() {
        for (i in 0 until 24) if (playing[i] >= 0) release(i)
    }
}
