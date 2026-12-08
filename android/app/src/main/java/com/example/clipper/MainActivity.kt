// SPDX-License-Identifier: GPL-3.0-only
// MainActivity.kt
// Phase 2's test screen: a top bar (volume, all notes off), the four strips, and a status line (audio, load, voices,
// MIDI). It follows the synth: whatever changes a strip (the screen, MIDI, a program change) shows within a tenth of
// a second. The real pages come in phase 3.
package com.example.clipper

import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlin.math.log10

class MainActivity : AppCompatActivity() {

    private lateinit var midiInput: MidiInputManager
    private lateinit var volume: ParamFader
    private lateinit var volumeText: TextView
    private lateinit var status: TextView
    private val strips = ArrayList<TestStrip>()
    private val handler = Handler(Looper.getMainLooper())

    private var catalogue: Catalogue? = null
    private val seen = IntArray(ClipperBridge.STRIPS) { -1 }   // the change counts last shown
    private var masterSeen = -1
    private var ticks = 0

    private val refresh = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            // Meters, every tick.
            for (s in strips) {
                s.showLive(meterFraction(ClipperBridge.meter(s.strip)), ClipperBridge.voices(s.strip), now)
            }
            // Settings, when they have changed (every other tick), once the catalogue is in.
            val c = catalogue
            if (c != null && ticks++ % 2 == 0) {
                for (i in 0 until ClipperBridge.STRIPS) {
                    val n = ClipperBridge.changes(i)
                    if (n != seen[i]) {
                        seen[i] = n
                        Engine.post({ StripModel.read(i, c.level) }) { m -> strips[i].show(m) }
                    }
                }
                val m = ClipperBridge.masterChanges()
                if (m != masterSeen && c.volume >= 0) {
                    masterSeen = m
                    Engine.post({
                        val v = ClipperBridge.masterGet(c.volume)
                        v to ClipperBridge.masterText(c.volume, v)
                    }) { (v, t) ->
                        volume.show(v)
                        volumeText.text = t
                    }
                }
                showStatus()
            }
            handler.postDelayed(this, 50)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        midiInput = MidiInputManager(this)
        val screen = buildScreen()
        // The status and navigation bars are hidden (hideSystemBars): the controls take the whole screen. A swipe in
        // from the edge shows the bars for a moment, over the controls. Only a camera cutout is kept clear of.
        ViewCompat.setOnApplyWindowInsetsListener(screen) { v, insets ->
            val cut = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            v.setPadding(cut.left + dp(10), cut.top + dp(6), cut.right + dp(10), cut.bottom + dp(6))
            insets
        }
        setContentView(screen)
        hideSystemBars()
    }

    override fun onStart() {
        super.onStart()
        Engine.acquire(this)              // (posts the start first: the catalogue below is read after it)
        midiInput.start()
        if (catalogue == null) {
            Engine.post({ Catalogue.read() }) { c ->
                catalogue = c
                strips.forEach { it.setCatalogue(c) }
                val vi = c.volumeInfo
                volume.setup("VOLUME", "VOLUME", vi[ClipperBridge.INFO_MIN], vi[ClipperBridge.INFO_MAX],
                    vi[ClipperBridge.INFO_DEF], false)
            }
        }
        seen.fill(-1)          // read everything again
        masterSeen = -1
        handler.post(refresh)
    }

    override fun onStop() {
        handler.removeCallbacks(refresh)
        midiInput.stop()
        Engine.release(this)
        super.onStop()
    }

    // Full screen: no status bar, no navigation bar. Swipe in from an edge to show them briefly.
    private fun hideSystemBars() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()      // hidden again after a menu, a dialog or another app
    }

    // ---- building ----

    private fun buildScreen(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0E0E0E.toInt())
        }
        root.addView(buildTopBar())

        val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (i in 0 until ClipperBridge.STRIPS) {
            val s = TestStrip(this, i)
            strips.add(s)
            line.addView(s, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                setMargins(dp(4), dp(4), dp(4), dp(4))
            })
        }
        root.addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        status = text("", 13f, TEXT_DIM).apply {
            maxLines = 2
            setPadding(dp(4), dp(6), dp(4), 0)
        }
        root.addView(status)
        return root
    }

    private fun buildTopBar(): View {
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), dp(4))
        }
        top.addView(text("CLIPPER", 20f, Color.WHITE, bold = true).apply { setPadding(0, 0, dp(12), 0) })
        top.addView(text("test screen", 13f, TEXT_DIM))
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

        volume = ParamFader(this, false, Color.WHITE).apply {
            setup("VOLUME", "VOLUME", 0, 4096, 2048, false)
            formatter = { "$it" }
            onChange = { v ->
                val c = catalogue
                if (c != null && c.volume >= 0) {
                    Engine.post({
                        ClipperBridge.masterSet(c.volume, v)
                        ClipperBridge.masterText(c.volume, ClipperBridge.masterGet(c.volume))
                    }) { t -> volumeText.text = t }
                }
            }
        }
        top.addView(volume, LinearLayout.LayoutParams(dp(260), LinearLayout.LayoutParams.WRAP_CONTENT))
        volumeText = text("", 13f, Color.WHITE)
        top.addView(volumeText, LinearLayout.LayoutParams(dp(64), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(6)
            marginEnd = dp(12)
        })
        top.addView(button("ALL OFF", 14f) { Engine.post { ClipperBridge.allNotesOff() } })
        return top
    }

    // ---- what is shown ----

    private fun showStatus() {
        val audio = if (ClipperBridge.isRunning()) {
            "audio ${ClipperBridge.deviceRate() / 100 / 10.0} kHz out (engines at 44.1 kHz), ${ClipperBridge.burst()} frames a burst"
        } else "audio off"
        val voices = (0 until ClipperBridge.STRIPS).sumOf { ClipperBridge.voices(it) }
        val devices = midiInput.connected.ifEmpty { listOf("none") }.joinToString(", ")
        status.text = "$audio   ·   load ${ClipperBridge.load()} % (peak ${ClipperBridge.loadPeak()} %)   ·   " +
            "$voices voices   ·   ${ClipperBridge.shed()} shed\n" +
            "MIDI controllers: $devices   ·   last: ${MidiMonitor.last}"
    }

    // The meter: -60 dB .. 0 dB across the strip.
    private fun meterFraction(m: Int): Float {
        if (m <= 0) return 0f
        val db = 20f * log10(m / 32767f)
        return ((db + 60f) / 60f).coerceIn(0f, 1f)
    }
}
