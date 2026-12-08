// SPDX-License-Identifier: GPL-3.0-only
// Params.kt
// What the screen reads from the synth: the sound catalogue (once), and a strip's state (whenever it changes).
// Both are read on the control thread (Engine.post).
package com.example.clipper

import kotlin.math.abs

fun signed(v: Int) = if (v > 0) "+$v" else if (v < 0) "−${abs(v)}" else "0"

// A factory sound: an engine and one of its sounds.
data class Sound(val engine: Int, val preset: Int)

// The engines, their sounds, and every sound by kind (BASS, KEYS ...), as the FM-1 lists them.
class Catalogue(
    val engineNames: List<String>,
    val presetNames: List<List<String>>,
    val kinds: List<Pair<String, List<Sound>>>,
    val level: Int,                  // the index of LEVEL in the strip parameters
    val volume: Int,                 // the index of VOLUME in the master's
    val volumeInfo: IntArray,
) {
    fun soundName(s: Sound) = presetNames.getOrNull(s.engine)?.getOrNull(s.preset) ?: "?"

    companion object {
        fun read(): Catalogue {
            val engines = ClipperBridge.engines()
            val names = (0 until engines).map { ClipperBridge.engineName(it) }
            val presets = (0 until engines).map { e -> (0 until ClipperBridge.presets(e)).map { ClipperBridge.presetName(e, it) } }
            val byKind = LinkedHashMap<String, MutableList<Sound>>()
            for (i in 0 until ClipperBridge.bankSize()) {
                val kind = ClipperBridge.bankKind(i).ifEmpty { "OTHER" }
                byKind.getOrPut(kind) { ArrayList() }.add(Sound(ClipperBridge.bankEngine(i), ClipperBridge.bankPreset(i)))
            }
            val volume = ClipperBridge.masterFind("VOLUME")
            return Catalogue(
                names, presets, byKind.map { it.key to it.value },
                ClipperBridge.paramFind("LEVEL"), volume, ClipperBridge.masterInfo(volume)
            )
        }
    }
}

// One strip, as the screen shows it.
class StripModel(
    val strip: Int,
    val engine: Int,
    val preset: Int,
    val channel: Int,
    val octave: Int,
    val level: Int,
    val levelInfo: IntArray,
    val levelText: String,
) {
    companion object {
        fun read(strip: Int, levelParam: Int): StripModel {
            val level = ClipperBridge.get(strip, levelParam)
            return StripModel(
                strip,
                ClipperBridge.engine(strip),
                ClipperBridge.preset(strip),
                ClipperBridge.channel(strip),
                ClipperBridge.octave(strip),
                level,
                ClipperBridge.paramInfo(strip, levelParam),
                ClipperBridge.paramText(strip, levelParam, level),
            )
        }
    }
}
