// SPDX-License-Identifier: GPL-3.0-only
// SamplesPage.kt
// Page 6, SAMPLES: at the left the four user slots, USR1-USR4, each loaded from a WAV file on the tablet as a sample
// (played by SAMPLE, SET = USRn, and GRAIN, SRC = USRn) or a wavetable (WAVE, TABL = USRn); at the right the
// recordings of what plays (REC: also on the top bar).
package com.example.clipper

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import java.io.File

// What the page asks of the screen: a WAV file to open, a file to save a copy into.
interface FilePicker {
    fun openWav(then: (Uri) -> Unit)
    fun createWav(name: String, then: (Uri) -> Unit)
}

@SuppressLint("ViewConstructor")
class SamplesPage(context: Context, private val files: FilePicker, private val onRecord: () -> Unit) :
    LinearLayout(context) {
    private var strip = 0
    private var catalogue: Catalogue? = null
    private val message = context.text("", 14f, Color.WHITE)
    private val cards = List(Slots.COUNT) { k -> SlotCard(k) }
    private val recordButton = context.button("● REC", 15f) { onRecord() }
    private val recordState = context.text("", 14f, TEXT_DIM)
    private val recList = LinearLayout(context).apply { orientation = VERTICAL }

    init {
        orientation = VERTICAL
        addView(message.apply { setPadding(context.dp(4), 0, 0, context.dp(6)) })
        val row = LinearLayout(context).apply { orientation = HORIZONTAL }

        val slots = context.panel("USER SLOTS")
        slots.addView(context.text("A WAV file as a sample: SAMPLE plays it (SET = USR1-6), GRAIN too (SRC). Up to " +
            "7.3 s; its root note from the file name (pad_C3.wav), else C4. As a wavetable: single cycles one after " +
            "another (Serum's 2048 points a frame) or one cycle; WAVE plays it (TABL = USR1-6). The slots are kept " +
            "with the app, not with a setup.", 13f, TEXT_DIM).apply {
            maxLines = 6
            setPadding(0, 0, 0, context.dp(6))
        })
        val slotBox = LinearLayout(context).apply { orientation = VERTICAL }
        cards.forEach { slotBox.addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = context.dp(6)
        }) }
        slots.addView(ScrollView(context).apply { addView(slotBox) }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        row.addView(slots, LayoutParams(0, LayoutParams.MATCH_PARENT, 1.3f).apply { setMargins(context.dp(4), 0, context.dp(4), 0) })

        val recs = context.panel("RECORDINGS")
        recs.addView(context.text("What plays, as heard (all strips, the master effects): WAV, 24 bit, 44.1 kHz. " +
            "SHARE sends one to another app; SAVE TO puts a copy in a folder of the tablet.", 13f, TEXT_DIM).apply {
            maxLines = 4
            setPadding(0, 0, 0, context.dp(6))
        })
        val recRow = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        recRow.addView(recordButton)
        recRow.addView(recordState.apply { setPadding(context.dp(12), 0, 0, 0) })
        recs.addView(recRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(8) })
        recs.addView(ScrollView(context).apply { addView(recList) }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        row.addView(recs, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { setMargins(context.dp(4), 0, context.dp(4), 0) })
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    fun setCatalogue(c: Catalogue) {
        catalogue = c
    }

    fun select(i: Int) {
        strip = i
        cards.forEach { it.showStrip() }
    }

    fun say(s: String) {
        message.text = s
    }

    // The slots and the recordings read again (the page opened, something changed).
    fun refresh() {
        Engine.post({ (0 until Slots.COUNT).map { Slots.info(it) } }) { infos ->
            infos.forEachIndexed { k, info -> cards[k].show(info) }
        }
        refreshRecordings()
    }

    // Every 100 ms while recording (and once after): the button and the time.
    fun showRecording(on: Boolean, seconds: Long) {
        recordButton.text = if (on) "■ STOP" else "● REC"
        recordButton.background = rounded(if (on) 0xFFE0443A.toInt() else CONTROL, context.dp(4).toFloat())
        recordState.text = if (on) "recording  ${seconds / 60}:${"%02d".format(seconds % 60)}" else ""
    }

    fun refreshRecordings() {
        recList.removeAllViews()
        val all = Recordings.list(context)
        if (all.isEmpty()) {
            recList.addView(context.text("none yet", 14f, TEXT_DIM).apply { setPadding(0, context.dp(8), 0, 0) })
        }
        for (f in all) {
            val box = LinearLayout(context).apply { orientation = VERTICAL; setPadding(0, context.dp(4), 0, context.dp(6)) }
            val secs = ((f.length() - 44) / 6 / 44100).coerceAtLeast(0)
            box.addView(context.text("${f.nameWithoutExtension}   ${secs / 60}:${"%02d".format(secs % 60)}", 15f, Color.WHITE))
            val actions = LinearLayout(context).apply { orientation = HORIZONTAL }
            fun act(label: String, go: () -> Unit) = actions.addView(context.button(label, 12f) { go() },
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = context.dp(6) })
            act(if (Recordings.playing == f.name) "■ STOP" else "▶ PLAY") { Recordings.togglePlay(f) { refreshRecordings() } }
            act("SHARE") { Recordings.share(context, f) }
            act("SAVE TO…") {
                files.createWav(f.name) { uri ->
                    say(if (Recordings.copyTo(context, f, uri)) "${f.nameWithoutExtension} saved" else "could not save it")
                }
            }
            act("RENAME") { askRename(f) }
            act("DELETE") {
                confirm("Delete ${f.nameWithoutExtension}?", "DELETE") {
                    Recordings.delete(f)
                    refreshRecordings()
                }
            }
            box.addView(actions)
            recList.addView(box)
        }
    }

    private fun askRename(f: File) {
        val input = EditText(context).apply {
            setText(f.nameWithoutExtension)
            selectAll()
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
        }
        AlertDialog.Builder(context)
            .setTitle("Rename ${f.nameWithoutExtension}")
            .setView(LinearLayout(context).apply {
                setPadding(context.dp(20), context.dp(8), context.dp(20), 0)
                addView(input, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            })
            .setPositiveButton("RENAME") { _, _ ->
                val to = Patches.clean(input.text.toString())
                if (to.isNotEmpty() && to != f.nameWithoutExtension && !Recordings.rename(f, to)) say("could not rename: $to is taken")
                refreshRecordings()
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun confirm(question: String, yes: String, then: () -> Unit) {
        AlertDialog.Builder(context)
            .setMessage(question)
            .setPositiveButton(yes) { _, _ -> then() }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    // ---- one slot ----

    @SuppressLint("ViewConstructor")
    private inner class SlotCard(private val k: Int) : LinearLayout(context) {
        private var info: Slots.Info? = null
        private val title = context.text("USR${k + 1}", 16f, Color.WHITE, bold = true)
        private val what = context.text("", 14f, TEXT_DIM)
        private val rootText = context.text("", 14f, Color.WHITE).apply { gravity = Gravity.CENTER }
        private val loop = ToggleButton(context, "LOOP", STRIP_COLOURS[1])
        private val use = context.button("PLAY ON STRIP 1", 12f) { useOnStrip() }
        private val sampleRow = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

        init {
            orientation = VERTICAL
            background = rounded(CONTROL, context.dp(4).toFloat())
            setPadding(context.dp(10), context.dp(6), context.dp(10), context.dp(8))
            val head = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            head.addView(title)
            head.addView(what.apply { setPadding(context.dp(12), 0, 0, 0) }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(head)

            val buttons = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            fun b(v: View) = buttons.addView(v, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginEnd = context.dp(6)
            })
            b(context.button("LOAD SAMPLE…", 12f) { pick(ClipperBridge.SLOT_SAMPLE) })
            b(context.button("LOAD WAVETABLE…", 12f) { pick(ClipperBridge.SLOT_WAVETABLE) })
            b(use)
            b(context.button("CLEAR", 12f) {
                if (info?.kind != ClipperBridge.SLOT_EMPTY) confirm("Clear USR${k + 1}?", "CLEAR") {
                    Slots.clear(context, k) { refresh(); say("USR${k + 1} cleared") }
                }
            })
            addView(buttons, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(6) })

            sampleRow.addView(context.text("ROOT", 11f, TEXT_DIM).apply { setPadding(0, 0, context.dp(4), 0) })
            sampleRow.addView(context.button("−", 14f) { setRoot(-1) })
            sampleRow.addView(rootText, LayoutParams(context.dp(52), LayoutParams.WRAP_CONTENT))
            sampleRow.addView(context.button("+", 14f) { setRoot(1) })
            sampleRow.addView(loop, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = context.dp(12) })
            sampleRow.addView(context.text("held notes loop the sample", 12f, TEXT_DIM).apply { setPadding(context.dp(8), 0, 0, 0) })
            loop.setOnClickListener {
                val i = info ?: return@setOnClickListener
                Slots.set(context, k, i.root, !i.loop) { refresh() }
            }
            addView(sampleRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(6) })
            show(Slots.Info(ClipperBridge.SLOT_EMPTY, "", 0, false, -1))
        }

        fun show(i: Slots.Info) {
            info = i
            what.text = when (i.kind) {
                ClipperBridge.SLOT_SAMPLE -> "SAMPLE  ·  ${i.name}  ·  ${i.secondsX10 / 10}.${i.secondsX10 % 10} s"
                ClipperBridge.SLOT_WAVETABLE -> "WAVETABLE  ·  ${i.name}"
                else -> "empty"
            }
            what.setTextColor(if (i.kind == ClipperBridge.SLOT_EMPTY) TEXT_DIM else Color.WHITE)
            sampleRow.visibility = if (i.kind == ClipperBridge.SLOT_SAMPLE) View.VISIBLE else View.GONE
            use.visibility = if (i.kind == ClipperBridge.SLOT_EMPTY) View.GONE else View.VISIBLE
            rootText.text = noteName(i.root)
            loop.on = i.loop
            showStrip()
        }

        fun showStrip() {
            use.text = "PLAY ON STRIP ${strip + 1}"
        }

        private fun noteName(n: Int): String {
            if (n < 0) return ""
            val names = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
            return "${names[n % 12]}${n / 12 - 1}"
        }

        private fun pick(kind: Int) {
            val start = {
                files.openWav { uri ->
                    say("loading…")
                    Slots.import(context, k, uri, kind, loop = false) { m ->
                        say(m)
                        refresh()
                    }
                }
            }
            if (info?.kind != ClipperBridge.SLOT_EMPTY) confirm("Replace what is in USR${k + 1}?", "REPLACE") { start() } else start()
        }

        private fun setRoot(d: Int) {
            val i = info ?: return
            Slots.set(context, k, (i.root + d).coerceIn(0, 127), i.loop) { refresh() }
        }

        // The chosen strip plays the slot: SAMPLE with SET = USRk, or WAVE with TABL = USRk.
        private fun useOnStrip() {
            val c = catalogue ?: return
            val i = info ?: return
            val e0 = c.p("E0")
            val s = strip
            val wave = i.kind == ClipperBridge.SLOT_WAVETABLE
            val engine = c.engineNames.indexOf(if (wave) "WAVE" else "SAMPLE")
            if (engine < 0 || e0 < 0) return
            Engine.post {
                ClipperBridge.setEngine(s, engine)
                ClipperBridge.set(s, e0, ClipperBridge.slotValue(k, i.kind))
            }
            say("strip ${s + 1} plays USR${k + 1} (${if (wave) "WAVE" else "SAMPLE"})")
        }
    }
}
