// SPDX-License-Identifier: GPL-3.0-only
// MasterPage.kt
// Page 4, MASTER · MONITOR: the master (volume, tempo and clock, bend range, tuning) and the monitor: the audio output
// (a USB audio interface can be chosen here), load, MIDI coming in, and the CCs a strip answers to. (The master
// effects are on page 3, EFFECTS.)
package com.example.clipper

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView

@SuppressLint("ViewConstructor")
class MasterPage(context: Context, private val outputs: Outputs) : LinearLayout(context) {
    private var catalogue: Catalogue? = null
    private val readout = context.text("", 15f, Color.WHITE)
    private val panels = ArrayList<ParamPanel>()

    private val output = ChoiceButton(context, 14f)
    private val audio = context.text("", 13f, Color.WHITE).apply { maxLines = 3 }
    private val load = context.text("", 13f, Color.WHITE).apply { maxLines = 2 }
    private val controllers = context.text("", 13f, Color.WHITE).apply { maxLines = 3 }
    private val last = context.text("", 13f, Color.WHITE)
    private val lights = List(16) { i -> context.text("${i + 1}", 12f, CONTROL).apply { gravity = Gravity.CENTER } }
    private val lightSeen = IntArray(16) { -1 }
    private val lightAt = LongArray(16)
    private val ccGuide = context.text("", 12f, TEXT_DIM).apply { maxLines = 40 }

    private fun panel(name: String, vararg keys: Pair<String, String?>): ParamPanel =
        ParamPanel(context, name, keys.toList(), Color.WHITE, { t -> readout.text = t ?: "" }, masterSend,
            find = { k -> catalogue?.m(k) ?: -1 }).also { panels.add(it) }

    private fun k(key: String, caption: String? = null) = key to caption

    // How hard the keyboard under the strips plays (the app's, not the synth's: kept by KeyVelocity).
    private val keyVelocity = ParamControl(context, false, Color.WHITE, { t -> readout.text = t ?: "" },
        { _, v, then -> KeyVelocity.set(v); then("${KeyVelocity.value}") }).apply {
        bind(0, "KEY_VELOCITY", "KEYS VELOCITY")
        show(KeyVelocity.state())
    }

    init {
        orientation = VERTICAL
        addView(readout.apply { setPadding(context.dp(4), context.dp(2), 0, context.dp(6)) })

        val master = panel("MASTER", k("VOLUME", "VOLUME"), k("TEMPO", "TEMPO"), k("SYNC", "CLOCK"),
            k("BEND_RANGE", "BEND RANGE"))
        master.addView(keyVelocity, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val tuning = panel("TUNING", k("FINE_TUNE", "FINE TUNE"), k("TUNE_SYS", "TUNING"), k("TUNE_ROOT", "ROOT"),
            k("TUNE_A4", "A4"))
        val row = LinearLayout(context).apply { orientation = HORIZONTAL }
        row.addView(column(master, tuning), LayoutParams(0, LayoutParams.MATCH_PARENT, 1.2f))
        row.addView(column(buildMonitor()), LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        row.addView(column(buildMidi()), LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        output.onChoose = { i ->
            outputs.choose(if (i == 0) "" else outputs.list.getOrNull(i - 1)?.key ?: "")
        }
    }

    private fun column(vararg views: View): View {
        val box = LinearLayout(context).apply { orientation = VERTICAL }
        views.forEach {
            box.addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = context.dp(8)
            })
        }
        return ScrollView(context).apply {
            addView(box)
            setPadding(context.dp(4), 0, context.dp(4), 0)
        }
    }

    private fun buildMonitor(): View {
        val box = context.panel("MONITOR")
        fun caption(s: String) = context.text(s, 11f, TEXT_DIM).apply { setPadding(0, context.dp(8), 0, context.dp(2)) }
        box.addView(caption("AUDIO OUTPUT"))
        box.addView(output, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        box.addView(audio)
        box.addView(caption("LOAD"))
        box.addView(load)
        return box
    }

    private fun buildMidi(): View {
        val box = context.panel("MIDI")
        fun caption(s: String) = context.text(s, 11f, TEXT_DIM).apply { setPadding(0, context.dp(8), 0, context.dp(2)) }
        box.addView(caption("CONTROLLERS"))
        box.addView(controllers)
        box.addView(caption("LAST MESSAGE"))
        box.addView(last)
        box.addView(caption("CHANNELS"))
        val grid = LinearLayout(context).apply { orientation = VERTICAL }
        for (r in 0 until 2) {
            val line = LinearLayout(context).apply { orientation = HORIZONTAL }
            for (c in 0 until 8) line.addView(lights[r * 8 + c], LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            grid.addView(line)
        }
        box.addView(grid)
        box.addView(caption("CCS ON A STRIP'S CHANNEL"))
        box.addView(ccGuide)
        return box
    }

    fun setCatalogue(c: Catalogue) {
        catalogue = c
        panels.forEach { it.resolve() }
        val lines = ArrayList<String>()
        c.keys.forEachIndexed { i, key ->
            val cc = c.ccs.getOrElse(i) { -1 }
            val name = if (key.startsWith("MAC")) "MACRO ${key.removePrefix("MAC")}" else fullName(key, key)
            if (cc >= 0) lines.add("CC $cc  $name")
        }
        lines.sortBy { it.substringAfter("CC ").substringBefore(" ").toIntOrNull() ?: 999 }
        lines.add("CC 0  bank, then PROGRAM CHANGE: a sound by kind")
        lines.add("CC 120, 123  the strip's notes off")
        ccGuide.text = lines.joinToString("\n")
    }

    fun show(m: MasterModel) {
        panels.forEach { it.show(m.params) }
        keyVelocity.show(KeyVelocity.state())
    }

    // The outputs list changed, or the choice.
    fun showOutputs() {
        val items = listOf("AUTOMATIC") + outputs.list.map { it.name }
        output.choices = items
        val i = outputs.list.indexOfFirst { it.key == outputs.chosenKey && outputs.chosenKey.isNotEmpty() }
        output.show(if (i >= 0) i + 1 else 0)
    }

    // Called every 100 ms while the page is shown.
    fun showStatus(connected: List<String>, now: Long) {
        val id = ClipperBridge.deviceId()
        val playing = outputs.list.firstOrNull { it.id == id }?.name ?: "the default output"
        audio.text = if (ClipperBridge.isRunning()) {
            "playing on $playing\n${ClipperBridge.deviceRate()} Hz out (engines at 44100 Hz), " +
                "${ClipperBridge.burst()} frames a burst"
        } else "audio off"
        val voices = (0 until ClipperBridge.STRIPS).sumOf { ClipperBridge.voices(it) }
        load.text = "${ClipperBridge.load()} % (peak ${ClipperBridge.loadPeak()} %)   ·   $voices voices   ·   " +
            "${ClipperBridge.shed()} shed"
        controllers.text = connected.ifEmpty { listOf("none (MidiSeq and other apps: \"Clipper Synth\")") }.joinToString("\n")
        last.text = MidiMonitor.last
        for (ch in 0 until 16) {
            val n = ClipperBridge.midiActivity(ch)
            if (n != lightSeen[ch]) {
                if (lightSeen[ch] >= 0) lightAt[ch] = now
                lightSeen[ch] = n
            }
            lights[ch].setTextColor(if (now - lightAt[ch] < 200) Color.WHITE else CONTROL)
            lights[ch].typeface = if (now - lightAt[ch] < 200) FONT_BOLD else FONT
        }
    }
}
