// SPDX-License-Identifier: GPL-3.0-only
// SoundPage.kt
// Page 2, SOUND: the chosen strip's sound, in three parts (its effects are on page 3, its macros on its strip card).
//   VOICE: the engine's own eight values (its names; RESET: back to the sound's own), the envelope, filter and voice
//   MOD: LFO 1, 2 and 3, envelope 2, and the twelve-slot modulation matrix
//   ARP: the arpeggiator
// Under them, the keyboard: it plays the strip shown (whatever its channel), to hear each change.
package com.example.clipper

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

@SuppressLint("ViewConstructor")
class SoundPage(context: Context, private val onSelect: (Int) -> Unit) : LinearLayout(context) {
    private var strip = 0
    private var catalogue: Catalogue? = null
    private val send = stripSend { strip }
    private val readout = context.text("", 15f, Color.WHITE)
    private val title = context.text("", 15f, Color.WHITE, bold = true)
    private val stripTabs = Tabs(context, (1..ClipperBridge.STRIPS).map { "STRIP $it" }, 14f, STRIP_COLOURS) { onSelect(it) }
    private val partTabs = Tabs(context, listOf("VOICE", "MOD", "ARP"), 14f) { showPart(it) }
    private val panels = ArrayList<ParamPanel>()
    private val parts = ArrayList<View>()
    private lateinit var matrixPanel: MatrixPanel
    private lateinit var enginePanel: ParamPanel
    val keyboard = Keyboard(context) { n, v -> ClipperBridge.play(strip, n, v) }

    private fun panel(name: String, vararg keys: Pair<String, String?>, rowDp: Int = 34,
                      action: Pair<String, () -> Unit>? = null): ParamPanel =
        ParamPanel(context, name, keys.toList(), Color.WHITE, { t -> readout.text = t ?: "" }, send,
            { k -> catalogue?.p(k) ?: -1 }, rowDp, action).also { panels.add(it) }

    private fun k(key: String, caption: String? = null) = key to caption

    init {
        orientation = VERTICAL
        val top = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        stripTabs.views.forEach { top.addView(it, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = context.dp(6) }) }
        top.addView(title.apply { setPadding(context.dp(12), 0, context.dp(12), 0) })
        top.addView(View(context), LayoutParams(0, 1, 1f))
        partTabs.views.forEach { top.addView(it, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = context.dp(6) }) }
        addView(top)
        addView(readout.apply { setPadding(context.dp(4), context.dp(4), 0, context.dp(4)) })

        // VOICE
        val engine = panel("ENGINE", k("E0"), k("E1"), k("E2"), k("E3"), k("E4"), k("E5"), k("E6"), k("E7"),
            rowDp = 56, action = "RESET" to { val s = strip; Engine.post { ClipperBridge.engineReset(s) } })
        enginePanel = engine
        val env = panel("ENVELOPE", k("ATK", "ATTACK"), k("DEC", "DECAY"), k("SUS", "SUSTAIN"), k("REL", "RELEASE"),
            k("ENV_FLT", "→ FILTER"), k("ENV_PIT", "→ PITCH"), k("ENV_SHP", "→ SHAPE"), k("VEL_FLT", "VELOCITY → FILT"))
        val voice = panel("FILTER · VOICE", k("FILTER", "DJ FILTER"), k("FMODEL", "FILTER MODEL"), k("VOICE", "VOICE MODE"),
            k("GLIDE", "GLIDE"), k("GLIDE_MODE", "GLIDE MODE"), k("PRIO", "PRIORITY"), k("ALLOC", "ALLOCATION"),
            k("DETUNE", "DETUNE"), k("SPREAD", "SPREAD"), k("VINTAGE", "VINTAGE"), k("MW_DST", "MOD WHEEL →"),
            k("AT_DST", "PRESSURE →"))
        parts.add(columns(listOf(engine), listOf(env), listOf(voice), weights = floatArrayOf(1.5f, 1f, 1.1f)))

        // MOD
        val lfo1 = panel("LFO 1", k("LFO_RATE", "RATE"), k("LFO_WAVE", "WAVE"), k("LFO_PHASE", "PHASE"),
            k("LFO_FADE", "FADE IN"), k("LFO_PIT", "→ PITCH"), k("LFO_FLT", "→ FILTER"), k("LFO_SHP", "→ SHAPE"),
            k("LFO_AMP", "→ LEVEL"))
        val lfo23 = panel("LFO 2 · LFO 3", k("L2_RATE", "2 RATE"), k("L2_WAVE", "2 WAVE"), k("L2_MODE", "2 MODE"),
            k("L3_RATE", "3 RATE"), k("L3_WAVE", "3 WAVE"), k("L3_MODE", "3 MODE"))
        val env2 = panel("ENVELOPE 2", k("E2_ATK", "ATTACK"), k("E2_DEC", "DECAY"), k("E2_SUS", "SUSTAIN"),
            k("E2_REL", "RELEASE"), k("E2_LOOP", "LOOP"))
        val matrix = MatrixPanel(context, { t -> readout.text = t ?: "" }, send) { key -> catalogue?.p(key) ?: -1 }
        parts.add(columns(listOf(lfo1), listOf(lfo23, env2), listOf(matrix), weights = floatArrayOf(1f, 1f, 2f)))

        // ARP
        val arp = panel("ARPEGGIATOR", k("ARP_MODE", "MODE"), k("ARP_RATE", "RATE"), k("ARP_OCT", "OCTAVES"),
            k("ARP_GATE", "GATE"), k("ARP_SWING", "SWING"), k("ARP_PROB", "PROBABILITY"), k("ARP_HOLD", "HOLD"),
            k("ARP_ORDER", "ORDER"), k("SPICE", "SPICE"), k("DICE", "DICE"), k("ARP_LOOP", "LOOP"))
        parts.add(columns(listOf(arp), listOf(), listOf()))

        val frame = FrameLayout(context)
        parts.forEach { frame.addView(it) }
        addView(frame, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(keyboard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            setMargins(context.dp(4), context.dp(6), context.dp(4), 0)
        })
        matrixPanel = matrix
        showPart(0)
    }

    // Columns of panels, each column scrolling on its own if the screen is short.
    private fun columns(vararg cols: List<View>, weights: FloatArray? = null): View {
        val row = LinearLayout(context).apply { orientation = HORIZONTAL }
        cols.forEachIndexed { i, col ->
            val box = LinearLayout(context).apply { orientation = VERTICAL }
            col.forEach { p ->
                box.addView(p, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = context.dp(8)
                })
            }
            val scroll = ScrollView(context).apply { addView(box) }
            row.addView(scroll, LayoutParams(0, LayoutParams.MATCH_PARENT, weights?.getOrNull(i) ?: 1f).apply {
                setMargins(context.dp(4), 0, context.dp(4), 0)
            })
        }
        return row
    }

    private fun showPart(n: Int) {
        parts.forEachIndexed { i, v -> v.visibility = if (i == n) View.VISIBLE else View.GONE }
        partTabs.show(n)
    }

    fun setCatalogue(c: Catalogue) {
        catalogue = c
        panels.forEach { it.resolve() }
        matrixPanel.resolve()
    }

    fun select(i: Int) {
        if (i != strip) keyboard.releaseAll()     // (its notes let go on the strip they started on)
        strip = i
        stripTabs.show(i)
        readout.text = ""
    }

    fun show(m: StripModel) {
        if (m.strip != strip) return
        val c = catalogue ?: return
        title.text = "${c.engineName(m.engine)} · ${c.presetNames.getOrNull(m.engine)?.getOrNull(m.preset) ?: ""}"
        title.setTextColor(STRIP_COLOURS[strip])
        enginePanel.titleView.text = "ENGINE: ${c.engineName(m.engine)}"
        panels.forEach { it.show(m.params) }
        matrixPanel.show(m.params, m.destOk)
    }
}

// The modulation matrix: twelve slots, each a source, a destination and an amount (as the FM-1's MOD page).
// The source menu leaves out SEQ1-4 (the FM-1's MOD SEQ, not in the app) and puts LFO3 after LFO2. MAC1-4 are the
// strip's four macro faders. A slot already set to a SEQ source (an old patch) still shows it.
@SuppressLint("ViewConstructor")
class MatrixPanel(
    context: Context,
    readout: (String?) -> Unit,
    private val send: Send,
    private val find: (String) -> Int,
) : LinearLayout(context) {
    private val slots = 12
    private val src = List(slots) { ChoiceButton(context, 13f) }
    private val dst = List(slots) { ChoiceButton(context, 13f) }
    private val amt = List(slots) { ParamControl(context, false, Color.WHITE, readout, send) }
    private val srcIndex = IntArray(slots) { -1 }
    private val dstIndex = IntArray(slots) { -1 }
    private val srcMin = IntArray(slots)
    private val dstMin = IntArray(slots)
    private val srcOrder = Array(slots) { IntArray(0) }   // the menu's items: each the value's offset from the minimum
    private val dstOrder = Array(slots) { IntArray(0) }

    init {
        orientation = VERTICAL
        background = rounded(PANEL, context.dp(6).toFloat())
        setPadding(context.dp(10), context.dp(6), context.dp(10), context.dp(8))
        addView(context.text("MODULATION MATRIX  (source → destination, amount)", 13f, Color.WHITE, bold = true).apply {
            setPadding(0, 0, 0, context.dp(4))
        })
        for (j in 0 until slots) {
            val row = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(context.text("${j + 1}", 13f, TEXT_DIM), LayoutParams(context.dp(24), LayoutParams.WRAP_CONTENT))
            row.addView(src[j], LayoutParams(context.dp(96), LayoutParams.WRAP_CONTENT))
            row.addView(context.text("→", 13f, TEXT_DIM).apply { setPadding(context.dp(6), 0, context.dp(6), 0) })
            row.addView(dst[j], LayoutParams(context.dp(96), LayoutParams.WRAP_CONTENT))
            row.addView(amt[j], LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = context.dp(8) })
            addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(2) })
            src[j].onChoose = { i ->
                val v = srcOrder[j].getOrNull(i)
                if (srcIndex[j] >= 0 && v != null) { src[j].show(i); send(srcIndex[j], srcMin[j] + v) { } }
            }
            dst[j].onChoose = { i ->
                val v = dstOrder[j].getOrNull(i)
                if (dstIndex[j] >= 0 && v != null) { dst[j].show(i); send(dstIndex[j], dstMin[j] + v) { } }
            }
        }
    }

    fun resolve() {
        for (j in 0 until slots) {
            val n = j + 1
            srcIndex[j] = find("M${n}_SRC")
            dstIndex[j] = find("M${n}_DST")
            amt[j].bind(find("M${n}_AMT"), "M${n}_AMT", "AMOUNT")
        }
    }

    fun show(params: List<ParamState>, destOk: BooleanArray) {
        for (j in 0 until slots) {
            params.getOrNull(srcIndex[j])?.let { p -> chooseSource(j, p); srcMin[j] = p.min }
            params.getOrNull(dstIndex[j])?.let { p -> chooseDest(j, p, destOk); dstMin[j] = p.min }
            amt[j].show(params.getOrNull(amt[j].index))
        }
    }

    private fun chooseSource(j: Int, p: ParamState) {
        val names = (p.choices ?: (p.min..p.max).map { "$it" }).map { it.trim() }
        val current = p.value - p.min
        val lfo3 = names.indexOf("LFO3")
        val order = ArrayList<Int>()
        names.forEachIndexed { i, n ->
            if (i == lfo3) {
                // (placed after LFO2)
            } else if (n.startsWith("SEQ")) {
                if (i == current) order.add(i)          // (kept while chosen)
            } else {
                order.add(i)
                if (n == "LFO2" && lfo3 >= 0) order.add(lfo3)
            }
        }
        if (lfo3 >= 0 && lfo3 !in order) order.add(lfo3)
        srcOrder[j] = order.toIntArray()
        src[j].choices = order.map { names[it] }
        src[j].show(order.indexOf(current))
    }

    // Destinations: OFF, the six every engine has (PITCH, CUTOFF: the filter the engine's own CUT also sets, SHAPE,
    // AMP, PAN, LFO2 RATE), then the engine's own values the matrix can move; not its lists (an algorithm, a table, a
    // model: the matrix leaves those), not its CUT (the same as CUTOFF), not an unnamed one. One of those still chosen
    // stays shown, marked "(none)". An engine value named as a common one is shown "E·PITCH".
    private fun chooseDest(j: Int, p: ParamState, destOk: BooleanArray) {
        val names = (p.choices ?: (p.min..p.max).map { "$it" }).map { it.trim() }
        val current = p.value - p.min
        val order = ArrayList<Int>()
        val labels = ArrayList<String>()
        names.forEachIndexed { i, n ->
            val v = p.min + i
            val common = v in 1..6
            val shown = v == 0 || common || (destOk.getOrElse(v) { true } && n != "CUT")
            if (shown || i == current) {
                order.add(i)
                labels.add(when {
                    v == 2 -> "CUTOFF"
                    v == 6 -> "LFO2 RATE"
                    !shown -> "$n (none)"
                    !common && v != 0 && n in COMMON_DEST -> "E·$n"
                    else -> n
                })
            }
        }
        dstOrder[j] = order.toIntArray()
        dst[j].choices = labels
        dst[j].show(order.indexOf(current))
    }

    private companion object {
        val COMMON_DEST = setOf("PITCH", "CUT", "CUTOFF", "SHAPE", "AMP", "PAN", "LFO2")
    }
}
