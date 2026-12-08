// SPDX-License-Identifier: GPL-3.0-only
// Widgets.kt
// The small parts the pages are built from: a choice button with a menu, a labelled fader, a toggle.
package com.example.clipper

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import kotlin.math.roundToInt

// Clipper's colours: a night sea (the background, panels, controls), sky, sun and sunset (the strips).
const val BACKGROUND = 0xFF081521.toInt()
const val TEXT_DIM = 0xFF8EA4BA.toInt()
const val PANEL = 0xFF102236.toInt()
const val CONTROL = 0xFF1B3550.toInt()
const val TRACK = 0xFF16293D.toInt()      // a fader's or meter's empty part

// One colour per strip: ocean blue, sky, sun, sunset.
val STRIP_COLOURS = intArrayOf(0xFF3FA2FF.toInt(), 0xFF9ED8FF.toInt(), 0xFFFFC94A.toInt(), 0xFFFF7F45.toInt())

// Condensed type everywhere: more of each name fits in the narrow strips.
val FONT: Typeface = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
val FONT_BOLD: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

fun Context.text(s: String, sizeSp: Float = 13f, colour: Int = Color.LTGRAY, bold: Boolean = false): TextView =
    TextView(this).apply {
        text = s
        textSize = sizeSp
        setTextColor(colour)
        typeface = if (bold) FONT_BOLD else FONT
        maxLines = 1
    }

fun rounded(colour: Int, radiusPx: Float, stroke: Int = 0, strokePx: Int = 0): GradientDrawable =
    GradientDrawable().apply {
        setColor(colour)
        cornerRadius = radiusPx
        if (strokePx > 0) setStroke(strokePx, stroke)
    }

// A button that shows its value; a tap opens the list to choose from.
class ChoiceButton(context: Context, sizeSp: Float = 15f) : TextView(context) {
    var choices: List<String> = emptyList()

    // Shorter names for the button itself (the menu shows the full ones); null: the same.
    var labels: List<String>? = null
    var index: Int = -1
        private set
    var onChoose: ((Int) -> Unit)? = null

    // The ▾ after the value (left off where room is short).
    var arrow = true

    init {
        textSize = sizeSp
        typeface = FONT
        setTextColor(Color.WHITE)
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
        val p = context.dp(8)
        setPadding(p, context.dp(4), p, context.dp(4))
        background = rounded(CONTROL, context.dp(4).toFloat())
        setOnClickListener {
            if (choices.isEmpty()) return@setOnClickListener
            val menu = PopupMenu(context, this)
            choices.forEachIndexed { i, c -> menu.menu.add(0, i, i, c) }
            menu.setOnMenuItemClickListener { item ->
                onChoose?.invoke(item.itemId)
                true
            }
            menu.show()
        }
    }

    fun show(i: Int) {
        index = i
        val t = labels?.getOrNull(i) ?: choices.getOrNull(i) ?: "—"
        text = if (arrow) "$t  ▾" else t
    }
}

// A button that is on or off.
class ToggleButton(context: Context, label: String, private val onColour: Int) : TextView(context) {
    var on = false
        set(v) {
            field = v
            background = rounded(if (v) onColour else CONTROL, context.dp(4).toFloat())
            setTextColor(if (v) Color.BLACK else Color.WHITE)
        }

    init {
        text = label
        textSize = 13f
        gravity = Gravity.CENTER
        typeface = FONT_BOLD
        setPadding(context.dp(10), context.dp(6), context.dp(10), context.dp(6))
        on = false
    }
}

fun Context.button(label: String, sizeSp: Float = 14f, onClick: () -> Unit): TextView =
    TextView(this).apply {
        text = label
        textSize = sizeSp
        gravity = Gravity.CENTER
        typeface = FONT_BOLD
        maxLines = 1
        setTextColor(Color.WHITE)
        setPadding(dp(10), dp(6), dp(10), dp(6))
        background = rounded(CONTROL, dp(4).toFloat())
        setOnClickListener { onClick() }
    }

// A fader with its label, for one integer parameter. vertical: label below; horizontal: label at the left.
// The owner sets the range and what a change does; show() moves it from the synth unless a finger is on it.
class ParamFader(context: Context, vertical: Boolean, colour: Int) : LinearLayout(context) {
    val fader = Fader(context)
    val label = TextView(context)
    var min = 0
    var max = 100
    var def = 0
    var name = ""                                // the full name (for the readout)
    var current = 0
        private set

    // A new value from the finger (already rounded and in range).
    var onChange: ((Int) -> Unit)? = null

    // A finger down or up, with the full name and value for a readout.
    var onReadout: ((String?) -> Unit)? = null
    var formatter: (Int) -> String = { signed(it) }

    init {
        orientation = if (vertical) VERTICAL else HORIZONTAL
        gravity = Gravity.CENTER_HORIZONTAL
        fader.vertical = vertical
        fader.stripDp = if (vertical) 18 else 14
        fader.accentColor = colour
        label.textSize = 11f
        label.typeface = FONT
        label.setTextColor(TEXT_DIM)
        label.maxLines = 1
        label.gravity = Gravity.CENTER
        if (vertical) {
            addView(fader, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
            addView(label, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        } else {
            gravity = Gravity.CENTER_VERTICAL
            addView(label, LayoutParams(context.dp(64), LayoutParams.WRAP_CONTENT))
            addView(fader, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
        fader.onValueChanged = { f ->
            val v = (min + f * (max - min)).roundToInt().coerceIn(min, max)
            if (v != current) {
                current = v
                onChange?.invoke(v)
            }
            onReadout?.invoke("$name   ${formatter(current)}")
        }
        fader.onTouchChanged = { down -> onReadout?.invoke(if (down) "$name   ${formatter(current)}" else null) }
    }

    fun setup(name: String, short: String, min: Int, max: Int, def: Int, bipolar: Boolean) {
        this.name = name
        this.min = min
        this.max = max
        this.def = def
        label.text = short
        fader.bipolar = bipolar
        fader.defaultValue = fraction(def)
    }

    // The synth's value; ignored while a finger is on the fader.
    fun show(v: Int) {
        if (fader.touching) return
        current = v
        fader.value = fraction(v)
    }

    private fun fraction(v: Int) = if (max == min) 0f else (v - min).toFloat() / (max - min)
}

// A titled panel.
fun Context.panel(title: String, colour: Int = Color.WHITE): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(PANEL, dp(6).toFloat())
        setPadding(dp(12), dp(8), dp(12), dp(10))
        addView(text(title, 13f, colour, bold = true).apply { setPadding(0, 0, 0, dp(6)) })
    }

fun View.weight(w: Float, vertical: Boolean = false, marginDp: Int = 0): View {
    val m = context.dp(marginDp)
    layoutParams = if (vertical) {
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, w).apply { setMargins(m, m, m, m) }
    } else {
        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, w).apply { setMargins(m, m, m, m) }
    }
    return this
}
