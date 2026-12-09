// SPDX-License-Identifier: GPL-3.0-only
// Controls.kt
// A control for one synth parameter, a strip's or the master's, built from what the core publishes: a fader for a
// number, a menu for a parameter with named values (some of the engine's own values switch between the two with the
// engine). It shows the synth's value (not while a finger is on it), sends the finger's, and names both in the
// readout while touched.
package com.example.clipper

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

// Sends a value to the synth: (parameter index, value, then: the value's text, on the UI thread).
typealias Send = (Int, Int, (String) -> Unit) -> Unit

// The two places values go. The set and the text are read on the control thread.
fun stripSend(strip: () -> Int): Send = { i, v, then ->
    val s = strip()
    Engine.post({
        ClipperBridge.set(s, i, v)
        ClipperBridge.paramText(s, i, ClipperBridge.get(s, i))
    }, then)
}

val masterSend: Send = { i, v, then ->
    Engine.post({
        ClipperBridge.masterSet(i, v)
        ClipperBridge.masterText(i, ClipperBridge.masterGet(i))
    }, then)
}

// vertical: a tall fader with a short label below (strip cards); else a row: name, fader or menu, value.
// tall (with vertical): the value above the fader, and a menu in its place for named values (the EFFECTS page).
@SuppressLint("ViewConstructor")
class ParamControl(
    context: Context,
    private val vertical: Boolean,
    colour: Int,
    private val readout: (String?) -> Unit,
    private val send: Send,
    rowDp: Int = 34,                          // a row's height (bigger: the ENGINE panel)
    private val tall: Boolean = false,
) : LinearLayout(context) {
    var index = -1
        private set
    var key = ""
        private set
    private var caption: String? = null       // the page's own name for it, else the firmware's label
    private var name = ""                     // for the readout
    private var state: ParamState? = null
    private var current = 0

    private val label = context.text("", if (vertical && !tall) 11f else 13f, TEXT_DIM).apply {
        gravity = if (vertical) Gravity.CENTER else Gravity.CENTER_VERTICAL
        if (tall) {
            maxLines = 1
            setAutoSizeTextTypeUniformWithConfiguration(9, 13, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }
    }
    private val baseColour = colour
    private val fader = Fader(context).apply {
        this.vertical = this@ParamControl.vertical
        stripDp = if (tall) 22 else if (this@ParamControl.vertical) 16 else if (rowDp > 40) 18 else 12
        accentColor = colour
    }

    // How much the fader changes the sound (the strip's BRITE and TIMBR): 2 clearly, the colour; 1 a little, darker;
    // 0 not audibly, very dark.
    fun shade(level: Int) {
        val f = when (level) { 2 -> 1f; 1 -> 0.55f; else -> 0.25f }
        val c = baseColour
        fader.accentColor = Color.rgb((Color.red(c) * f).toInt(), (Color.green(c) * f).toInt(), (Color.blue(c) * f).toInt())
    }
    private val value = context.text("", 13f, Color.WHITE).apply { gravity = Gravity.CENTER_VERTICAL or Gravity.END }
    private val choice = ChoiceButton(context, 13f)

    init {
        if (vertical) {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            if (tall) {
                value.gravity = Gravity.CENTER
                choice.gravity = Gravity.CENTER
                choice.arrow = false
                choice.visibility = View.GONE
                addView(value, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = context.dp(4)
                })
                addView(choice, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    setMargins(context.dp(2), 0, context.dp(2), context.dp(4))
                })
            }
            addView(fader, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
            addView(label, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        } else {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(rowDp)
            addView(label, LayoutParams(context.dp(112), LayoutParams.WRAP_CONTENT))
            addView(fader, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(choice, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(value, LayoutParams(context.dp(78), LayoutParams.WRAP_CONTENT))
            choice.visibility = View.GONE
        }
        fader.onValueChanged = { f ->
            val p = state
            if (p != null) {
                val v = (p.min + f * (p.max - p.min)).roundToInt().coerceIn(p.min, p.max)
                if (v != current) {
                    current = v
                    send(index, v) { t ->
                        value.text = t
                        readout("$name   $t")
                    }
                }
            }
        }
        fader.onTouchChanged = { down -> readout(if (down) "$name   ${value.text}" else null) }
        choice.onChoose = { i ->
            val p = state
            if (p != null) {
                current = p.min + i
                choice.show(i)
                send(index, current) { t -> value.text = t }
            }
        }
    }

    // Which parameter this is (index -1: none, the control is hidden).
    fun bind(index: Int, key: String, caption: String? = null) {
        this.index = index
        this.key = key
        this.caption = caption
        state = null
        visibility = if (index < 0) View.GONE else View.VISIBLE
    }

    fun show(p: ParamState?) {
        if (p == null || index < 0) return
        state = p
        val l = caption ?: p.label
        label.text = l
        name = caption ?: fullName(key, p.label)
        if (!vertical || tall) {
            val named = p.choices != null
            // (tall: the fader's room is kept, empty, so the labels stay in line; a menu is given more width)
            fader.visibility = if (!named) View.VISIBLE else if (tall) View.INVISIBLE else View.GONE
            choice.visibility = if (named) View.VISIBLE else View.GONE
            value.visibility = if (named) View.GONE else View.VISIBLE
            if (named) {
                choice.choices = p.choices!!
                if (!choice.isPressed) choice.show(p.value - p.min)
            }
            if (tall) (layoutParams as? LayoutParams)?.let { lp ->
                val w = if (named) 1.6f else 1f
                if (lp.weight != w) {
                    lp.weight = w
                    layoutParams = lp
                }
            }
        }
        fader.bipolar = p.bipolar
        fader.defaultValue = fraction(p, p.def)
        if (!fader.touching) {
            current = p.value
            fader.value = fraction(p, p.value)
            value.text = p.text
        }
    }

    private fun fraction(p: ParamState, v: Int) = if (p.max == p.min) 0f else (v - p.min).toFloat() / (p.max - p.min)
}

// A titled panel of rows, one per key. caption: the panel's own name for a key (else the firmware's label).
@SuppressLint("ViewConstructor")
class ParamPanel(
    context: Context,
    title: String,
    keys: List<Pair<String, String?>>,
    colour: Int,
    readout: (String?) -> Unit,
    send: Send,
    private val find: (String) -> Int,
    rowDp: Int = 34,
    action: Pair<String, () -> Unit>? = null,   // a button at the right of the title (the ENGINE panel's RESET)
    vertical: Boolean = false,                  // tall faders side by side, filling the panel's height (EFFECTS)
) : LinearLayout(context) {
    val controls = keys.map { (k, caption) ->
        ParamControl(context, vertical, colour, readout, send, rowDp, tall = vertical).also { it.bind(-1, k, caption) }
    }
    private val keyCaptions = keys
    val titleView: TextView = context.text(title, 13f, Color.WHITE, bold = true)

    init {
        orientation = VERTICAL
        background = rounded(PANEL, context.dp(6).toFloat())
        setPadding(context.dp(10), context.dp(6), context.dp(10), context.dp(8))
        val head = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(titleView, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        if (action != null) head.addView(context.button(action.first, 12f) { action.second() })
        addView(head, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(4) })
        if (vertical) {
            val row = LinearLayout(context).apply { orientation = HORIZONTAL }
            controls.forEach { row.addView(it, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                setMargins(context.dp(3), 0, context.dp(3), 0)
            }) }
            addView(row, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        } else {
            controls.forEach { addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)) }
        }
    }

    // The keys found in the catalogue (once it is read).
    fun resolve() {
        controls.forEachIndexed { j, c -> c.bind(find(keyCaptions[j].first), keyCaptions[j].first, keyCaptions[j].second) }
    }

    fun show(params: List<ParamState>) {
        controls.forEach { c -> if (c.index >= 0) c.show(params.getOrNull(c.index)) }
    }
}

// A row of tabs (pages, sub-pages, strips): one chosen.
class Tabs(context: Context, labels: List<String>, sizeSp: Float, private val colours: IntArray? = null,
           onChoose: (Int) -> Unit) {
    val views: List<TextView> = labels.mapIndexed { i, l -> context.button(l, sizeSp) { onChoose(i) } }
    private val ctx = context

    fun show(chosen: Int) {
        views.forEachIndexed { i, t ->
            val c = colours?.getOrNull(i) ?: Color.WHITE
            t.background = rounded(if (i == chosen) c else CONTROL, ctx.dp(4).toFloat())
            t.setTextColor(if (i == chosen) Color.BLACK else (colours?.getOrNull(i) ?: Color.WHITE))
        }
    }
}
