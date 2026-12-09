// SPDX-License-Identifier: GPL-3.0-only
// PatchPage.kt (after Tonitor's)
// Page 4: saved patches. At the left, strip patches: one strip's sounds and settings, saved from the chosen strip and
// loaded onto it (the strip keeps its MIDI channel, octave and mute). At the right, setups: everything at once, the
// four strips and the master.
package com.example.clipper

import android.annotation.SuppressLint
import androidx.appcompat.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView

@SuppressLint("ViewConstructor")
class PatchPage(context: Context, private val onSelect: (Int) -> Unit) : LinearLayout(context) {

    private var strip = 0
    private var model: StripModel? = null
    private var catalogue: Catalogue? = null

    private val tabs = List(ClipperBridge.STRIPS) { i ->
        context.text("${i + 1}", 18f, STRIP_COLOURS[i], bold = true).apply {
            gravity = Gravity.CENTER
            setOnClickListener { onSelect(i) }
        }
    }
    private val saveStrip = context.button("SAVE STRIP 1", 15f) { askSaveStrip() }
    private val stripList = LinearLayout(context).apply { orientation = VERTICAL }
    private val setupList = LinearLayout(context).apply { orientation = VERTICAL }
    private val message = context.text("", 14f, Color.WHITE)

    init {
        orientation = VERTICAL
        val top = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(context.text("STRIP", 13f, TEXT_DIM).apply { setPadding(0, 0, context.dp(8), 0) })
        tabs.forEach { top.addView(it, LayoutParams(context.dp(44), context.dp(40))) }
        top.addView(message.apply { setPadding(context.dp(16), 0, 0, 0) }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(top)

        val panels = LinearLayout(context).apply { orientation = HORIZONTAL }
        panels.addView(buildPanel("STRIP PATCHES",
            "One strip's sound and settings. Tap a name to load it onto the chosen strip (it keeps its MIDI " +
                "channel, octave and mute).", saveStrip, stripList).weight(1f, marginDp = 4))
        panels.addView(buildPanel("SETUPS",
            "Everything: the four strips (sounds, channels, octaves) and the master. Tap a name to load it.",
            LinearLayout(context).apply {
                orientation = HORIZONTAL
                addView(context.button("SAVE SETUP", 15f) { askSaveSetup() })
                addView(context.button("INITIALIZE", 15f) { askInitialize() },
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = context.dp(10) })
            }, setupList).weight(1f, marginDp = 4))
        addView(panels, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    private fun buildPanel(title: String, note: String, save: android.view.View, list: LinearLayout): LinearLayout {
        val box = context.panel(title)
        box.addView(context.text(note, 13f, TEXT_DIM).apply {
            maxLines = 3
            setPadding(0, 0, 0, context.dp(8))
        })
        box.addView(save, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = context.dp(8)
        })
        val scroll = ScrollView(context).apply { addView(list) }
        box.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        return box
    }

    // ---- what is shown ----

    fun select(i: Int) {
        strip = i
        tabs.forEachIndexed { j, t ->
            t.background = if (j == i) rounded(CONTROL, context.dp(4).toFloat(), STRIP_COLOURS[j], context.dp(2)) else null
        }
        saveStrip.text = "SAVE STRIP ${i + 1}"
        saveStrip.background = rounded(STRIP_COLOURS[i], context.dp(4).toFloat())
        saveStrip.setTextColor(Color.BLACK)
        refresh()
    }

    fun setCatalogue(c: Catalogue) {
        catalogue = c
        refresh()
    }

    fun show(m: StripModel) {
        if (m.strip == strip) model = m
    }

    // Reads the lists again (after a save, rename or delete, and when the page is opened).
    fun refresh() {
        fill(stripList, Patches.Kind.STRIP)
        fill(setupList, Patches.Kind.SETUP)
    }

    private fun fill(list: LinearLayout, kind: Patches.Kind) {
        list.removeAllViews()
        val entries = Patches.list(context, kind)
        if (entries.isEmpty()) {
            list.addView(context.text("none saved yet", 14f, TEXT_DIM).apply { setPadding(0, context.dp(8), 0, 0) })
        }
        for (e in entries) {
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, context.dp(3), 0, context.dp(3))
            }
            val load = context.button(e.name, 16f) {
                if (kind == Patches.Kind.STRIP) loadStrip(e.name) else askLoadSetup(e.name)
            }.apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                typeface = FONT
            }
            row.addView(load, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            e.engine?.let { eng ->
                row.addView(context.text(catalogue?.engineName(eng) ?: "", 13f, TEXT_DIM).apply {
                    gravity = Gravity.CENTER
                }, LayoutParams(context.dp(84), LayoutParams.WRAP_CONTENT))
            }
            row.addView(context.button("RENAME", 12f) { askRename(kind, e.name) },
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = context.dp(6) })
            row.addView(context.button("DELETE", 12f) { askDelete(kind, e.name) },
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = context.dp(6) })
            list.addView(row)
        }
    }

    private fun say(s: String) {
        message.text = s
    }

    // ---- saving ----

    private fun askSaveStrip() {
        val m = model
        val c = catalogue
        val suggestion = if (m != null && c != null) {
            c.presetNames.getOrNull(m.engine)?.getOrNull(m.preset) ?: c.engineName(m.engine)
        } else "STRIP ${strip + 1}"
        val s = strip
        askName("Save strip ${s + 1} as", suggestion, Patches.Kind.STRIP) { name ->
            Patches.saveStrip(context, s, name) { ok ->
                say(if (ok) "strip ${s + 1} saved as $name" else "could not save strip ${s + 1}")
                refresh()
            }
        }
    }

    private fun askSaveSetup() {
        val n = Patches.list(context, Patches.Kind.SETUP).size + 1
        askName("Save the setup as", "SETUP $n", Patches.Kind.SETUP) { name ->
            Patches.saveSetup(context, name) { ok ->
                say(if (ok) "setup saved as $name" else "could not save the setup")
                refresh()
            }
        }
    }

    // A name for a new patch; asks before replacing one of the same name.
    private fun askName(title: String, suggestion: String, kind: Patches.Kind, then: (String) -> Unit) {
        val input = EditText(context).apply {
            setText(suggestion)
            selectAll()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setSingleLine()
        }
        AlertDialog.Builder(context)
            .setTitle(title)
            .setView(padded(input))
            .setPositiveButton("SAVE") { _, _ ->
                val name = Patches.clean(input.text.toString())
                when {
                    name.isEmpty() -> say("a name is needed")
                    Patches.exists(context, kind, name) -> confirm("Replace $name?", "REPLACE") { then(name) }
                    else -> then(name)
                }
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    // ---- loading ----

    private fun loadStrip(name: String) {
        val s = strip
        Patches.loadStrip(context, s, name) { ok ->
            say(if (ok) "$name loaded onto strip ${s + 1}" else "could not load $name")
        }
    }

    // Everything back to the start (channels 1-4, the master's defaults), then each strip a random engine and one of
    // its sounds, a different engine per strip. Saved patches and setups stay.
    private fun askInitialize() {
        confirm("Initialize? All four strips and the master go back to the start, each strip with a random engine " +
            "and sound (saved patches and setups stay). Save the setup first to keep it.", "INITIALIZE") {
            Engine.post({
                ClipperBridge.reset()
                val engines = (0 until ClipperBridge.engines()).shuffled()
                (0 until ClipperBridge.STRIPS).joinToString(", ") { s ->
                    val e = engines[s % engines.size]
                    val p = (0 until maxOf(1, ClipperBridge.presets(e))).random()
                    ClipperBridge.setSound(s, e, p)
                    ClipperBridge.stripReset(s)      // (its own macros and sends, not those of the start)
                    "${ClipperBridge.engineName(e)} ${ClipperBridge.presetName(e, p)}"
                }
            }) { names -> say("initialized: $names") }
        }
    }

    private fun askLoadSetup(name: String) {
        confirm("Load $name? It replaces all four strips and the master.", "LOAD") {
            Patches.loadSetup(context, name) { ok -> say(if (ok) "setup $name loaded" else "could not load $name") }
        }
    }

    // ---- the list ----

    private fun askRename(kind: Patches.Kind, from: String) {
        val input = EditText(context).apply {
            setText(from)
            selectAll()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setSingleLine()
        }
        AlertDialog.Builder(context)
            .setTitle("Rename $from")
            .setView(padded(input))
            .setPositiveButton("RENAME") { _, _ ->
                val to = Patches.clean(input.text.toString())
                when {
                    to.isEmpty() || to == from -> {}
                    Patches.rename(context, kind, from, to) -> say("$from renamed $to")
                    else -> say("could not rename: $to is taken")
                }
                refresh()
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun askDelete(kind: Patches.Kind, name: String) {
        confirm("Delete $name?", "DELETE") {
            Patches.delete(context, kind, name)
            say("$name deleted")
            refresh()
        }
    }

    private fun confirm(question: String, yes: String, then: () -> Unit) {
        AlertDialog.Builder(context)
            .setMessage(question)
            .setPositiveButton(yes) { _, _ -> then() }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun padded(v: android.view.View): android.view.View =
        LinearLayout(context).apply {
            setPadding(context.dp(20), context.dp(8), context.dp(20), 0)
            addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
}
