// SPDX-License-Identifier: GPL-3.0-only
// EffectsPage.kt
// Page 3, EFFECTS: the chosen strip's own effects (its insert, drive and the sends to the master effects) beside the
// master effects all four strips share (delay, reverb, chorus, EQ, compressor, DJ filter, DUST).
package com.example.clipper

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView

@SuppressLint("ViewConstructor")
class EffectsPage(context: Context, private val onSelect: (Int) -> Unit) : LinearLayout(context) {
    private var strip = 0
    private var catalogue: Catalogue? = null
    private val readout = context.text("", 15f, Color.WHITE)
    private val stripTabs = Tabs(context, (1..ClipperBridge.STRIPS).map { "STRIP $it" }, 14f, STRIP_COLOURS) { onSelect(it) }
    private val stripPanels = ArrayList<ParamPanel>()
    private val masterPanels = ArrayList<ParamPanel>()
    private val stripSendTo = stripSend { strip }

    private fun k(key: String, caption: String? = null) = key to caption

    private fun stripPanel(name: String, vararg keys: Pair<String, String?>): ParamPanel =
        ParamPanel(context, name, keys.toList(), Color.WHITE, { t -> readout.text = t ?: "" }, stripSendTo,
            { key -> catalogue?.p(key) ?: -1 }).also { stripPanels.add(it) }

    private fun masterPanel(name: String, vararg keys: Pair<String, String?>): ParamPanel =
        ParamPanel(context, name, keys.toList(), Color.WHITE, { t -> readout.text = t ?: "" }, masterSend,
            { key -> catalogue?.m(key) ?: -1 }).also { masterPanels.add(it) }

    init {
        orientation = VERTICAL
        val top = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        stripTabs.views.forEach { top.addView(it, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = context.dp(6) }) }
        top.addView(readout.apply { setPadding(context.dp(12), 0, 0, 0) }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(top, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(6) })

        val insert = stripPanel("INSERT", k("INS_TYPE", "TYPE"), k("INS_A", "A"), k("INS_B", "B"), k("INS_C", "C"),
            k("INS_MIX", "MIX"))
        val sends = stripPanel("DRIVE · SENDS", k("DIST", "DRIVE"), k("CHORUS", "→ CHORUS"), k("DELAY", "→ DELAY"),
            k("REVERB", "→ REVERB"))
        val delay = masterPanel("DELAY", k("DLY_TIME", "TIME"), k("DLY_MODE", "MODE"), k("DLY_FDBK", "FEEDBACK"),
            k("DLY_COLOR", "COLOUR"), k("DLY_MIX", "LEVEL"))
        val chorus = masterPanel("CHORUS", k("CHO_RATE", "RATE"), k("CHO_DEPTH", "DEPTH"))
        val reverb = masterPanel("REVERB", k("REV_TYPE", "TYPE"), k("REV_SIZE", "SIZE"), k("REV_DAMP", "DAMPING"),
            k("REV_PRE", "PRE-DELAY"))
        val tone = masterPanel("EQ · DYNAMICS", k("EQ_LOW", "EQ LOW"), k("EQ_MID", "EQ MID"), k("EQ_HIGH", "EQ HIGH"),
            k("COMP", "COMPRESSOR"), k("DJ_FILTER", "DJ FILTER"), k("DUST", "DUST"))

        val row = LinearLayout(context).apply { orientation = HORIZONTAL }
        row.addView(column(insert, sends), LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        row.addView(column(delay, chorus), LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        row.addView(column(reverb), LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        row.addView(column(tone), LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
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

    fun setCatalogue(c: Catalogue) {
        catalogue = c
        stripPanels.forEach { it.resolve() }
        masterPanels.forEach { it.resolve() }
    }

    fun select(i: Int) {
        strip = i
        stripTabs.show(i)
        readout.text = ""
        stripPanels[0].titleView.text = "STRIP ${i + 1} · INSERT"
        stripPanels[1].titleView.text = "STRIP ${i + 1} · DRIVE · SENDS"
        stripPanels.forEach { it.titleView.setTextColor(STRIP_COLOURS[i]) }
    }

    fun show(m: StripModel) {
        if (m.strip == strip) stripPanels.forEach { it.show(m.params) }
    }

    fun show(m: MasterModel) {
        masterPanels.forEach { it.show(m.params) }
    }
}
