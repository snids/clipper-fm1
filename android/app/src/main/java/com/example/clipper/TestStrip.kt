// SPDX-License-Identifier: GPL-3.0-only
// TestStrip.kt
// Phase 2's plain strip card: MIDI channel and octave, engine, sound, a browser of every sound by kind, notes to
// hold, the level, a meter and the voices sounding. (The real strip card comes in phase 3.)
package com.example.clipper

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView

@SuppressLint("ViewConstructor")
class TestStrip(context: Context, val strip: Int) : LinearLayout(context) {
    private val colour = STRIP_COLOURS[strip]
    private var catalogue: Catalogue? = null
    private var model: StripModel? = null

    private val channel = ChoiceButton(context, 14f)
    private val activity = context.text("●", 14f, CONTROL)
    private val octave = context.text("OCT 0", 14f, Color.WHITE).apply { gravity = Gravity.CENTER }
    private val engine = ChoiceButton(context, 15f)
    private val sound = ChoiceButton(context, 15f)
    private val browse = context.button("BROWSE BY KIND  ▾", 13f) { openBrowser() }
    private val level = ParamFader(context, false, colour)
    private val levelText = context.text("", 12f, TEXT_DIM)
    private val meter = MeterView(context, colour)
    private val voices = context.text("0 voices", 12f, TEXT_DIM)

    private var activitySeen = -1
    private var activityAt = 0L

    init {
        orientation = VERTICAL
        background = rounded(PANEL, context.dp(6).toFloat(), colour, context.dp(1))
        val pad = context.dp(10)
        setPadding(pad, pad, pad, pad)

        // number, channel, activity, octave
        val head = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(context.text("${strip + 1}", 26f, colour, bold = true).apply { setPadding(0, 0, context.dp(10), 0) })
        channel.choices = listOf("CH OFF") + (1..16).map { "CH $it" }
        channel.onChoose = { i -> Engine.post { ClipperBridge.setChannel(strip, i) } }
        head.addView(channel)
        head.addView(activity.apply { setPadding(context.dp(6), 0, 0, 0) })
        head.addView(View(context), LayoutParams(0, 1, 1f))
        head.addView(context.button("−", 16f) { shiftOctave(-1) })
        head.addView(octave, LayoutParams(context.dp(64), LayoutParams.WRAP_CONTENT))
        head.addView(context.button("+", 16f) { shiftOctave(1) })
        addView(head)

        addView(caption("ENGINE"))
        engine.onChoose = { e -> Engine.post { ClipperBridge.setEngine(strip, e) } }
        addView(engine, full())
        addView(caption("SOUND"))
        sound.onChoose = { p -> Engine.post { ClipperBridge.setPreset(strip, p) } }
        addView(sound, full())
        addView(browse, full().apply { topMargin = context.dp(8) })

        // notes to hold, on the strip's channel (through the synth's MIDI input, as a controller's would be)
        val play = LinearLayout(context).apply { orientation = HORIZONTAL }
        play.addView(holdButton("HOLD C4", intArrayOf(60)), LayoutParams(0, context.dp(56), 1f).apply { marginEnd = context.dp(6) })
        play.addView(holdButton("HOLD CHORD", intArrayOf(48, 60, 64, 67, 71)), LayoutParams(0, context.dp(56), 1f))
        addView(play, full().apply { topMargin = context.dp(10) })

        addView(View(context), LayoutParams(1, 0, 1f))
        addView(caption("LEVEL"))
        level.setup("LEVEL", "", 0, 127, 100, false)
        level.formatter = { "$it" }
        level.onChange = { v ->
            val i = catalogue?.level ?: -1
            Engine.post({
                if (i >= 0) {
                    ClipperBridge.set(strip, i, v)
                    ClipperBridge.paramText(strip, i, ClipperBridge.get(strip, i))
                } else ""
            }) { t -> levelText.text = t }
        }
        addView(level, full())
        addView(levelText)
        addView(meter, LayoutParams(LayoutParams.MATCH_PARENT, context.dp(8)).apply { topMargin = context.dp(8) })
        addView(voices)
    }

    private fun caption(s: String) = context.text(s, 11f, TEXT_DIM).apply { setPadding(0, context.dp(8), 0, context.dp(2)) }

    private fun full() = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)

    private fun shiftOctave(d: Int) {
        val o = ((model?.octave ?: 0) + d).coerceIn(-3, 3)
        Engine.post { ClipperBridge.setOctave(strip, o) }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun holdButton(label: String, notes: IntArray): TextView =
        context.button(label, 13f) {}.apply {
            var held = -1                          // the channel the notes went out on
            setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        val ch = model?.channel ?: 0
                        if (ch in 1..16) {
                            held = ch - 1
                            v.background = rounded(colour, context.dp(4).toFloat())
                            (v as TextView).setTextColor(Color.BLACK)
                            for (n in notes) MidiMonitor.receive("screen", 0x90 or held, n, 100)
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (held >= 0) {
                            for (n in notes) MidiMonitor.receive("screen", 0x80 or held, n, 0)
                            held = -1
                        }
                        v.background = rounded(CONTROL, context.dp(4).toFloat())
                        (v as TextView).setTextColor(Color.WHITE)
                    }
                }
                true
            }
        }

    // Every factory sound, kind by kind (as the FM-1's sound list): a menu per kind, "SOUND · ENGINE" in each.
    private fun openBrowser() {
        val c = catalogue ?: return
        val menu = PopupMenu(context, browse)
        var id = 0
        val chosen = HashMap<Int, Sound>()
        for ((kind, sounds) in c.kinds) {
            val sub = menu.menu.addSubMenu("$kind  (${sounds.size})")
            for (s in sounds) {
                chosen[id] = s
                sub.add(0, id++, 0, "${c.soundName(s)}  ·  ${c.engineNames.getOrElse(s.engine) { "?" }}")
            }
        }
        menu.setOnMenuItemClickListener { item ->
            val s = chosen[item.itemId] ?: return@setOnMenuItemClickListener false
            Engine.post { ClipperBridge.setSound(strip, s.engine, s.preset) }
            true
        }
        menu.show()
    }

    fun setCatalogue(c: Catalogue) {
        catalogue = c
        engine.choices = c.engineNames
        model?.let { show(it) }
    }

    fun show(m: StripModel) {
        model = m
        channel.show(m.channel.coerceIn(0, 16))
        octave.text = "OCT ${signed(m.octave)}"
        val c = catalogue
        if (c != null) {
            engine.show(m.engine)
            sound.choices = c.presetNames.getOrElse(m.engine) { emptyList() }
            sound.show(m.preset)
        }
        level.setup("LEVEL", "", m.levelInfo[ClipperBridge.INFO_MIN], m.levelInfo[ClipperBridge.INFO_MAX],
            m.levelInfo[ClipperBridge.INFO_DEF], m.levelInfo[ClipperBridge.INFO_BIPOLAR] != 0)
        level.show(m.level)
        levelText.text = m.levelText
    }

    // Called every 50 ms by the screen.
    fun showLive(meterFraction: Float, voiceCount: Int, now: Long) {
        meter.level = meterFraction
        voices.text = if (voiceCount == 1) "1 voice" else "$voiceCount voices"
        val ch = model?.channel ?: 0
        val n = if (ch in 1..16) ClipperBridge.midiActivity(ch - 1) else activitySeen
        if (n != activitySeen) {
            activitySeen = n
            activityAt = now
        }
        activity.setTextColor(if (now - activityAt < 150) colour else CONTROL)
    }
}

// A thin level bar.
class MeterView(context: Context, colour: Int) : View(context) {
    private val back = Paint().apply { color = 0xFF262626.toInt() }
    private val fill = Paint().apply { color = colour }
    var level = 0f
        set(v) {
            if (v != field) {
                field = v
                invalidate()
            }
        }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), back)
        canvas.drawRect(0f, 0f, width * level.coerceIn(0f, 1f), height.toFloat(), fill)
    }
}
