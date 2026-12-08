// SPDX-License-Identifier: GPL-3.0-only
// Fader.kt (after Mutables' TapeFader)
// A plain strip: a dark bar with a coloured fill up to the value. No thumb.
// vertical: a tall strip, the bottom is the minimum. bipolar: filled from the middle (filter, macros), with a mark there.
// Double-tap: back to the default value.
package com.example.clipper

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View

class Fader @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var vertical: Boolean = false
    var bipolar: Boolean = false
        set(v) {
            field = v
            invalidate()
        }

    // Width of the strip in dp (height, for horizontal strips).
    var stripDp: Int = 24
        set(v) {
            field = v
            requestLayout()
            invalidate()
        }

    // 0 .. 1
    var value: Float = 0.5f
        set(v) {
            field = v.coerceIn(0f, 1f)
            invalidate()
        }

    var defaultValue: Float = 0f

    var accentColor: Int = 0xFF3FC6CF.toInt()
        set(c) {
            field = c
            fillPaint.color = c
            invalidate()
        }

    var onValueChanged: ((Float) -> Unit)? = null

    // A finger is on the fader (the screen does not move it from the synth meanwhile).
    var touching: Boolean = false
        private set
    var onTouchChanged: ((Boolean) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF262626.toInt() }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3FC6CF.toInt() }
    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF808080.toInt() }
    private val stripRect = RectF()
    private val fillRect = RectF()

    private val taps = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            value = defaultValue
            onValueChanged?.invoke(value)
            return true
        }
    })

    private fun dp(v: Int): Int = (v * density).toInt()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (vertical) {
            setMeasuredDimension(
                resolveSize(dp(stripDp + 20), widthMeasureSpec),
                resolveSize(dp(200), heightMeasureSpec)
            )
        } else {
            setMeasuredDimension(
                MeasureSpec.getSize(widthMeasureSpec),
                resolveSize(dp(stripDp + 12), heightMeasureSpec)
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val strip = stripDp * density
        val corner = 2 * density
        val from = if (bipolar) 0.5f else 0f
        val lo = minOf(from, value)
        val hi = maxOf(from, value)

        if (vertical) {
            val left = w / 2 - strip / 2
            val right = w / 2 + strip / 2
            stripRect.set(left, 0f, right, h)
            canvas.drawRoundRect(stripRect, corner, corner, trackPaint)
            fillRect.set(left, h - hi * h, right, h - lo * h)
            canvas.drawRoundRect(fillRect, corner, corner, fillPaint)
            if (bipolar) {
                canvas.drawRect(left - 3 * density, h / 2 - density, right + 3 * density, h / 2 + density, markPaint)
            }
        } else {
            val top = h / 2 - strip / 2
            val bottom = h / 2 + strip / 2
            stripRect.set(0f, top, w, bottom)
            canvas.drawRoundRect(stripRect, corner, corner, trackPaint)
            fillRect.set(lo * w, top, hi * w, bottom)
            canvas.drawRoundRect(fillRect, corner, corner, fillPaint)
            if (bipolar) {
                canvas.drawRect(w / 2 - density, top - 3 * density, w / 2 + density, bottom + 3 * density, markPaint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        if (taps.onTouchEvent(event) && event.actionMasked != MotionEvent.ACTION_MOVE) {
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                setTouching(true)
                setFromTouch(event)
            }
            MotionEvent.ACTION_MOVE -> setFromTouch(event)
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                setTouching(false)
                performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                setTouching(false)
            }
        }
        return true
    }

    private fun setTouching(t: Boolean) {
        if (touching != t) {
            touching = t
            onTouchChanged?.invoke(t)
        }
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun setFromTouch(event: MotionEvent) {
        val raw = if (vertical) 1f - event.y / height else event.x / width
        val v = raw.coerceIn(0f, 1f)
        if (v != value) {
            value = v
            onValueChanged?.invoke(v)
        }
    }
}
