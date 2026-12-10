// SPDX-License-Identifier: GPL-3.0-only
// StripCard.kt
// Page 1's strip: number (tap: choose it for the SOUND and PATCHES pages), MIDI channel with an activity light,
// octave; engine, sound (◀ ▶ step), a browser of every sound by kind; MUTE, the arpeggiator and its HOLD; eight
// faders: the four macros, two effects (FX switches the pair), level and pan; a meter and the voices sounding.
package com.example.clipper

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupMenu

@SuppressLint("ViewConstructor")
class StripCard(context: Context, val strip: Int, private val onSelect: (Int) -> Unit) : LinearLayout(context) {
    private val colour = STRIP_COLOURS[strip]
    private var catalogue: Catalogue? = null
    private var model: StripModel? = null

    // The effect pairs the two FX faders show, in turn.
    private val USER_SOURCE = setOf("SAMPLE", "GRAIN", "WAVE")
    private val fxPairs = listOf("FILTER" to "DIST", "CHORUS" to "DELAY", "REVERB" to "INS_MIX")
    private val fxNames = listOf("DJ FILTER · DRIVE", "CHORUS · DELAY", "REVERB · INSERT")
    private var fx = 0

    private val number = context.text("${strip + 1}", 26f, colour, bold = true).apply {
        gravity = Gravity.CENTER
        setOnClickListener { onSelect(strip) }
    }
    private val channel = ChoiceButton(context, 14f)
    private val activity = context.text("●", 14f, CONTROL)
    private val octave = context.text("0", 15f, Color.WHITE).apply { gravity = Gravity.CENTER }
    private val engine = ChoiceButton(context, 15f)
    private val sound = ChoiceButton(context, 15f)
    private val browse = context.button("SOUNDS BY KIND  ▾", 13f) { openBrowser() }
    private val mute = ToggleButton(context, "MUTE", colour)
    private val arp = ChoiceButton(context, 13f)
    private val hold = ToggleButton(context, "HOLD", colour)
    private val fxButton = context.button("FX  DJ FILTER · DRIVE", 12f) { nextFx() }
    // RST: the faders as the sound sets them, pan and filter centred (a sound change keeps them); not the level, not
    // the sound itself
    private val resetButton = context.button("RST", 12f) {
        Engine.post { ClipperBridge.stripReset(strip) }
        showReadout("RESET · the faders as the sound sets them, level kept")
    }
    private val readout = context.text("", 13f, Color.WHITE).apply { gravity = Gravity.CENTER }
    private val send = stripSend { strip }
    private val faders = List(8) { ParamControl(context, true, colour, { t -> showReadout(t) }, send) }
    private val meter = MeterView(context, colour)
    private val voices = context.text("", 12f, TEXT_DIM)

    private var activitySeen = -1
    private var activityAt = 0L
    private var selected = false

    init {
        orientation = VERTICAL
        val pad = context.dp(8)
        setPadding(pad, pad, pad, pad)
        showSelected()

        // number, channel, activity, octave
        val head = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(number, LayoutParams(context.dp(40), LayoutParams.WRAP_CONTENT))
        // KEYS (the keyboard below the strips), OFF, then MIDI channels 1-16
        channel.choices = listOf("KEYS", "CH OFF") + (1..16).map { "CH $it" }
        channel.onChoose = { i ->
            val ch = if (i == 0) ClipperBridge.KEYS else i - 1
            Engine.post { ClipperBridge.setChannel(strip, ch) }
            if (i == 0) onSelect(strip)            // (KEYS chosen: the keyboard plays this strip)
        }
        head.addView(channel)
        head.addView(activity.apply { setPadding(context.dp(6), 0, 0, 0) })
        head.addView(View(context), LayoutParams(0, 1, 1f))
        head.addView(context.text("OCT", 11f, TEXT_DIM).apply { setPadding(0, 0, context.dp(4), 0) })
        head.addView(context.button("−", 15f) { shiftOctave(-1) })
        head.addView(octave, LayoutParams(context.dp(34), LayoutParams.WRAP_CONTENT))
        head.addView(context.button("+", 15f) { shiftOctave(1) })
        addView(head)

        engine.onChoose = { e -> Engine.post { ClipperBridge.setEngine(strip, e) } }
        addView(engine, full().apply { topMargin = context.dp(6) })
        val soundRow = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        soundRow.addView(context.button("◀", 13f) { stepSound(-1) })
        soundRow.addView(sound, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = context.dp(4)
            marginEnd = context.dp(4)
        })
        soundRow.addView(context.button("▶", 13f) { stepSound(1) })
        sound.onChoose = { p -> Engine.post { ClipperBridge.setPreset(strip, p) } }
        addView(soundRow, full().apply { topMargin = context.dp(4) })
        addView(browse, full().apply { topMargin = context.dp(4) })

        // MUTE, arpeggiator, HOLD
        val arpRow = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        mute.setOnClickListener { setKey("MUTE", if (mute.on) 0 else 1) }
        hold.setOnClickListener { setKey("ARP_HOLD", if (hold.on) 0 else 1) }
        arp.onChoose = { i -> setKey("ARP_MODE", i) }
        arpRow.addView(mute)
        arpRow.addView(context.text("ARP", 11f, TEXT_DIM).apply { setPadding(context.dp(8), 0, context.dp(4), 0) })
        arpRow.addView(arp, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(4) })
        arpRow.addView(hold)
        addView(arpRow, full().apply { topMargin = context.dp(6) })

        addView(LinearLayout(context).apply {
            orientation = HORIZONTAL
            addView(fxButton, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(resetButton, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                leftMargin = context.dp(6)
            })
        }, full().apply { topMargin = context.dp(6) })
        addView(readout, full().apply { topMargin = context.dp(2) })
        val row = LinearLayout(context).apply { orientation = HORIZONTAL }
        faders.forEach { row.addView(it, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)) }
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(meter, LayoutParams(LayoutParams.MATCH_PARENT, context.dp(6)).apply { topMargin = context.dp(6) })
        addView(voices)
    }

    private fun full() = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)

    private fun showReadout(t: String?) {
        readout.text = t ?: ""
    }

    private fun setKey(key: String, v: Int) {
        val i = catalogue?.p(key) ?: return
        if (i >= 0) send(i, v) { }
    }

    private fun shiftOctave(d: Int) {
        val o = ((model?.octave ?: 0) + d).coerceIn(-3, 3)
        Engine.post { ClipperBridge.setOctave(strip, o) }
    }

    private fun stepSound(d: Int) {
        val m = model ?: return
        val n = catalogue?.presetNames?.getOrNull(m.engine)?.size ?: return
        if (n > 0) {
            val p = (m.preset + d + n) % n
            Engine.post { ClipperBridge.setPreset(strip, p) }
        }
    }

    private fun nextFx() {
        fx = (fx + 1) % fxPairs.size
        fxButton.text = "FX  ${fxNames[fx]}"
        bindFaders()
        model?.let { m -> faders.forEach { f -> if (f.index >= 0) f.show(m.params.getOrNull(f.index)) } }
    }

    private fun bindFaders() {
        val c = catalogue ?: return
        val keys = listOf("MAC1", "MAC2", "MAC3", "MAC4", fxPairs[fx].first, fxPairs[fx].second, "LEVEL", "PAN")
        // (FILTER: the strip's DJ filter after the sound, low-pass left, high-pass right; not the sound's own CUT)
        keys.forEachIndexed { j, k -> faders[j].bind(c.p(k), k, if (k == "FILTER") "DJ" else null) }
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
                sub.add(0, id++, 0, "${c.soundName(s)}  ·  ${c.engineName(s.engine)}")
            }
        }
        menu.setOnMenuItemClickListener { item ->
            val s = chosen[item.itemId] ?: return@setOnMenuItemClickListener false
            Engine.post { ClipperBridge.setSound(strip, s.engine, s.preset) }
            true
        }
        menu.show()
    }

    var selectedStrip: Boolean
        get() = selected
        set(v) {
            selected = v
            showSelected()
        }

    private fun showSelected() {
        background = rounded(PANEL, context.dp(6).toFloat(), colour, context.dp(if (selected) 3 else 1))
    }

    fun setCatalogue(c: Catalogue) {
        catalogue = c
        engine.choices = c.engineNames
        bindFaders()
        model?.let { show(it) }
    }

    fun show(m: StripModel) {
        model = m
        val c = catalogue ?: return
        channel.show(if (m.channel == ClipperBridge.KEYS) 0 else m.channel.coerceIn(0, 16) + 1)
        octave.text = signed(m.octave)
        engine.show(m.engine)
        sound.choices = c.presetNames.getOrElse(m.engine) { emptyList() }
        // SAMPLE, GRAIN, WAVE playing a user slot (SET / SRC / TABL on SOUND): the button says so, "USR1 · SAW ENSEMBLE"
        // (the sound's other values are still that factory sound's)
        val source = if (c.engineName(m.engine) in USER_SOURCE) m.params.getOrNull(c.p("E0"))?.text else null
        sound.labels = if (source != null && source.startsWith("USR"))
            sound.choices.mapIndexed { i, n -> if (i == m.preset) "$source · $n" else n } else null
        sound.show(m.preset)
        mute.on = m.value(c.p("MUTE")) != 0
        hold.on = m.value(c.p("ARP_HOLD")) != 0
        val arpState = m.params.getOrNull(c.p("ARP_MODE"))
        if (arpState?.choices != null) {
            arp.choices = arpState.choices
            arp.show(arpState.value - arpState.min)
        }
        faders.forEach { f -> if (f.index >= 0) f.show(m.params.getOrNull(f.index)) }
        faders[0].shade(c.macroImpact(m.engine, m.preset, 0))      // BRITE, TIMBR: how much they change this sound
        faders[1].shade(c.macroImpact(m.engine, m.preset, 1))
    }

    // Called every 50 ms by the screen.
    fun showLive(meterFraction: Float, voiceCount: Int, now: Long) {
        meter.level = meterFraction
        voices.text = if (voiceCount == 1) "1 voice" else "$voiceCount voices"
        val ch = model?.channel ?: 0
        val n = if (ch in 1..16 || ch == ClipperBridge.KEYS) ClipperBridge.midiActivity(ch - 1) else activitySeen
        if (n != activitySeen) {
            activitySeen = n
            activityAt = now
        }
        activity.setTextColor(if (now - activityAt < 150) colour else CONTROL)
    }
}

// A thin level bar.
class MeterView(context: Context, colour: Int) : View(context) {
    private val back = Paint().apply { color = TRACK }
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
