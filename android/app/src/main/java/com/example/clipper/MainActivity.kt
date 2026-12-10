// SPDX-License-Identifier: GPL-3.0-only
// MainActivity.kt
// The screen: a top bar (pages, volume, all notes off) over page 1 (the four strips and the keyboard), page 2 (the chosen strip's
// sound), page 3 (its effects and the master effects), page 4 (the master and the monitor), page 5 (patches) or
// page 6 (samples: the user slots, recordings; REC is on the top bar too). It follows the synth: whatever changes a
// setting (the screen, a MIDI CC, a program change, a loaded patch) shows within a tenth of a second.
package com.example.clipper

import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlin.math.log10

class MainActivity : AppCompatActivity() {

    private lateinit var midiInput: MidiInputManager
    private lateinit var outputs: Outputs
    private lateinit var volume: ParamControl
    private lateinit var pageStrips: LinearLayout
    private lateinit var keyboard: Keyboard
    private lateinit var pageSound: SoundPage
    private lateinit var pageEffects: EffectsPage
    private lateinit var pageMaster: MasterPage
    private lateinit var pagePatches: PatchPage
    private lateinit var pageSamples: SamplesPage
    private lateinit var recButton: TextView
    private var wasRecording = false
    private lateinit var tabs: Tabs
    private val cards = ArrayList<StripCard>()
    private val handler = Handler(Looper.getMainLooper())

    private var catalogue: Catalogue? = null
    private var page = 0
    private var selected = 0
    private val models = arrayOfNulls<StripModel>(ClipperBridge.STRIPS)
    private val seen = IntArray(ClipperBridge.STRIPS) { -1 }   // the change counts last shown
    private val again = BooleanArray(ClipperBridge.STRIPS)     // read once more (a MIDI CC lands a block later)
    private var masterSeen = -1
    private var masterAgain = false
    private var ticks = 0

    // The system's file pickers: a WAV to load into a slot, a file to save a recording's copy into.
    private var onOpened: ((Uri) -> Unit)? = null
    private var onCreated: ((Uri) -> Unit)? = null
    private val openWavLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val then = onOpened
        onOpened = null
        if (uri != null) then?.invoke(uri)
    }
    private val createWavLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri ->
        val then = onCreated
        onCreated = null
        if (uri != null) then?.invoke(uri)
    }
    private val picker = object : FilePicker {
        override fun openWav(then: (Uri) -> Unit) {
            onOpened = then
            openWavLauncher.launch(arrayOf("audio/*"))
        }
        override fun createWav(name: String, then: (Uri) -> Unit) {
            onCreated = then
            createWavLauncher.launch(name)
        }
    }

    private val refresh = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            // Meters, every tick.
            for (c in cards) {
                c.showLive(meterFraction(ClipperBridge.meter(c.strip)), ClipperBridge.voices(c.strip), now)
            }
            // Settings, when they have changed (every other tick), once the catalogue is in.
            if (catalogue != null && ticks++ % 2 == 0) {
                for (i in 0 until ClipperBridge.STRIPS) {
                    val n = ClipperBridge.changes(i)
                    if (n != seen[i] || again[i]) {
                        again[i] = n != seen[i]
                        seen[i] = n
                        readStrip(i)
                    }
                }
                val m = ClipperBridge.masterChanges()
                if (m != masterSeen || masterAgain) {
                    masterAgain = m != masterSeen
                    masterSeen = m
                    readMaster()
                }
                if (page == 3) pageMaster.showStatus(midiInput.connected, now)
                showRecording()
            }
            handler.postDelayed(this, 50)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        KeyVelocity.load(this)
        midiInput = MidiInputManager(this)
        outputs = Outputs(this) { if (::pageMaster.isInitialized) pageMaster.showOutputs() }
        val screen = buildScreen()
        // The status and navigation bars are hidden (hideSystemBars): the controls take the whole screen. A swipe in
        // from the edge shows the bars for a moment, over the controls. Only a camera cutout is kept clear of.
        ViewCompat.setOnApplyWindowInsetsListener(screen) { v, insets ->
            val cut = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            v.setPadding(cut.left + dp(8), cut.top + dp(6), cut.right + dp(8), cut.bottom + dp(6))
            insets
        }
        setContentView(screen)
        hideSystemBars()
        showPage(0)
        select(0)
    }

    override fun onStart() {
        super.onStart()
        Engine.acquire(this)              // (posts the start first: the catalogue below is read after it)
        midiInput.start()
        outputs.start()
        if (catalogue == null) {
            Engine.post({ Catalogue.read() }) { c ->
                catalogue = c
                cards.forEach { it.setCatalogue(c) }
                pageSound.setCatalogue(c)
                pageEffects.setCatalogue(c)
                pageMaster.setCatalogue(c)
                pagePatches.setCatalogue(c)
                pageSamples.setCatalogue(c)
                volume.bind(c.m("VOLUME"), "VOLUME", "VOLUME")
            }
        }
        seen.fill(-1)          // read everything again
        masterSeen = -1
        handler.post(refresh)
    }

    override fun onStop() {
        if (Recordings.recording) stopRecording()     // (the file completed: the sound stops with the app)
        Recordings.stopPlaying()
        keyboard.releaseAll()
        pageSound.keyboard.releaseAll()
        handler.removeCallbacks(refresh)
        outputs.stop()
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
            setBackgroundColor(BACKGROUND)
        }
        root.addView(buildTopBar())

        val pages = FrameLayout(this)
        pageStrips = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val cardRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (i in 0 until ClipperBridge.STRIPS) {
            val card = StripCard(this, i) { s -> select(s) }
            cards.add(card)
            cardRow.addView(card, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                setMargins(dp(4), dp(4), dp(4), dp(4))
            })
        }
        pageStrips.addView(cardRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        // the keyboard plays the chosen strip, if its channel is KEYS (a pad let go: every strip on KEYS)
        keyboard = Keyboard(this) { n, v -> ClipperBridge.keys(selected, n, v) }
        pageStrips.addView(keyboard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(4), dp(4), dp(4), 0) })
        pageSound = SoundPage(this) { s -> select(s) }
        pageEffects = EffectsPage(this) { s -> select(s) }
        pageMaster = MasterPage(this, outputs)
        pagePatches = PatchPage(this) { s -> select(s) }
        pageSamples = SamplesPage(this, picker) { toggleRecording() }
        pages.addView(pageStrips)
        pages.addView(pageSound)
        pages.addView(pageEffects)
        pages.addView(pageMaster)
        pages.addView(pagePatches)
        pages.addView(pageSamples)
        root.addView(pages, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        return root
    }

    private fun buildTopBar(): View {
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), dp(4))
        }
        top.addView(text("CLIPPER", 20f, Color.WHITE, bold = true).apply { setPadding(0, 0, dp(16), 0) })
        tabs = Tabs(this, listOf("STRIPS", "SOUND", "EFFECTS", "MASTER · MONITOR", "PATCHES", "SAMPLES"), 14f) { showPage(it) }
        tabs.views.forEachIndexed { i, t ->
            top.addView(t, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                if (i > 0) marginStart = dp(6)
            })
        }
        volume = ParamControl(this, false, Color.WHITE, { }, masterSend)
        top.addView(volume, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(16)
            marginEnd = dp(10)
        })
        recButton = button("● REC", 14f) { toggleRecording() }
        top.addView(recButton, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
        top.addView(button("ALL OFF", 14f) { Engine.post { ClipperBridge.allNotesOff() } })
        return top
    }

    // ---- what is shown ----

    private fun showPage(n: Int) {
        page = n
        if (n != 0) keyboard.releaseAll()
        if (n != 1) pageSound.keyboard.releaseAll()
        pageStrips.visibility = if (n == 0) View.VISIBLE else View.GONE
        pageSound.visibility = if (n == 1) View.VISIBLE else View.GONE
        pageEffects.visibility = if (n == 2) View.VISIBLE else View.GONE
        pageMaster.visibility = if (n == 3) View.VISIBLE else View.GONE
        pagePatches.visibility = if (n == 4) View.VISIBLE else View.GONE
        pageSamples.visibility = if (n == 5) View.VISIBLE else View.GONE
        if (n == 5) pageSamples.refresh()
        if (n == 3) pageMaster.showOutputs()
        if (n == 4) pagePatches.refresh()
        tabs.show(n)
    }

    // The strip the SOUND, EFFECTS and PATCHES pages show.
    private fun select(i: Int) {
        selected = i
        cards.forEach { it.selectedStrip = it.strip == i }
        pageSound.select(i)
        pageEffects.select(i)
        pagePatches.select(i)
        pageSamples.select(i)
        models[i]?.let {
            pageSound.show(it)
            pageEffects.show(it)
            pagePatches.show(it)
        }
        showKeys()
    }

    // The STRIPS keyboard: lit for the chosen strip if it is on KEYS, dimmed (playing nothing) otherwise. Pads held
    // on another strip are not let go (they reach it when released).
    private fun showKeys() {
        keyboard.colour = STRIP_COLOURS[selected]
        keyboard.active = models[selected]?.channel == ClipperBridge.KEYS
    }

    private fun readStrip(i: Int) {
        Engine.post({ StripModel.read(i) }) { m ->
            models[i] = m
            cards[i].show(m)
            if (i == selected) showKeys()
            pageSound.show(m)
            pageEffects.show(m)
            pagePatches.show(m)
        }
    }

    private fun readMaster() {
        Engine.post({ MasterModel.read() }) { m ->
            pageMaster.show(m)
            pageEffects.show(m)
            volume.show(m.params.getOrNull(volume.index))
        }
    }

    // ---- recording ----

    private fun toggleRecording() {
        if (Recordings.recording) {
            stopRecording()
        } else if (!Recordings.start(this)) {
            pageSamples.say("could not start recording")
        }
        showRecording()
    }

    private fun stopRecording() {
        val name = Recordings.stop()
        pageSamples.say(if (name != null) "recorded: $name (SAMPLES page)" else "nothing recorded")
        pageSamples.refreshRecordings()
    }

    // The REC buttons: red with the time while recording.
    private fun showRecording() {
        val on = Recordings.recording
        if (!on && !wasRecording) return
        wasRecording = on
        val secs = if (on) Recordings.seconds() else 0L
        recButton.text = if (on) "■ ${secs / 60}:${"%02d".format(secs % 60)}" else "● REC"
        recButton.background = rounded(if (on) 0xFFE0443A.toInt() else CONTROL, dp(4).toFloat())
        pageSamples.showRecording(on, secs)
    }

    // The meter: -60 dB .. 0 dB across the strip.
    private fun meterFraction(m: Int): Float {
        if (m <= 0) return 0f
        val db = 20f * log10(m / 32767f)
        return ((db + 60f) / 60f).coerceIn(0f, 1f)
    }
}
