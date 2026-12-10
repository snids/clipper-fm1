// SPDX-License-Identifier: GPL-3.0-only
// Params.kt
// What the screen reads from the synth: the sound catalogue and the parameter lists (once), a strip's state and the
// master's (whenever they change). Read on the control thread (Engine.post); the models are then only read.
package com.example.clipper

import kotlin.math.abs

fun signed(v: Int) = if (v > 0) "+$v" else if (v < 0) "−${abs(v)}" else "0"

// A factory sound: an engine and one of its sounds.
data class Sound(val engine: Int, val preset: Int)

// The engines, their sounds, every sound by kind (BASS, KEYS ...) as the FM-1 lists them, and the parameter keys.
class Catalogue(
    val engineNames: List<String>,
    val presetNames: List<List<String>>,
    val kinds: List<Pair<String, List<Sound>>>,
    val keys: List<String>,          // the strip parameters' keys, by index
    val masterKeys: List<String>,
    val ccs: IntArray,               // the CC that sets each strip parameter, -1 none
    val impact: List<IntArray>,      // per engine and sound: how much BRITE and TIMBR change it (macroImpact)
) {
    private val index = keys.withIndex().associate { it.value to it.index }
    private val masterIndex = masterKeys.withIndex().associate { it.value to it.index }

    fun p(key: String): Int = index[key] ?: -1
    fun m(key: String): Int = masterIndex[key] ?: -1
    fun soundName(s: Sound) = presetNames.getOrNull(s.engine)?.getOrNull(s.preset) ?: "?"
    fun engineName(e: Int) = engineNames.getOrElse(e) { "?" }
    // How much macro k (0 BRITE, 1 TIMBR) changes the factory sound: 0 not audibly, 1 a little, 2 clearly.
    fun macroImpact(engine: Int, preset: Int, k: Int): Int =
        ((impact.getOrNull(engine)?.getOrNull(preset) ?: 0xF) shr (2 * k)) and 3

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
            val n = ClipperBridge.paramCount()
            return Catalogue(
                names, presets, byKind.map { it.key to it.value },
                (0 until n).map { ClipperBridge.paramKey(it) },
                (0 until ClipperBridge.masterCount()).map { ClipperBridge.masterKey(it) },
                IntArray(n) { ClipperBridge.paramCc(it) },
                (0 until engines).map { e -> IntArray(presets[e].size) { ClipperBridge.macroImpact(e, it) } },
            )
        }
    }
}

// One parameter as the screen shows it: its range, its label (the firmware's), its value and the value's text, and
// for a parameter with named values, the names.
class ParamState(
    val min: Int,
    val max: Int,
    val def: Int,
    val bipolar: Boolean,
    val label: String,
    val value: Int,
    val text: String,
    val choices: List<String>?,
)

private fun state(info: IntArray, label: String, value: Int, text: (Int) -> String): ParamState {
    val min = info[ClipperBridge.INFO_MIN]
    val max = info[ClipperBridge.INFO_MAX]
    val named = info[ClipperBridge.INFO_ENUM] != 0 && max - min in 0..63
    return ParamState(
        min, max, info[ClipperBridge.INFO_DEF], info[ClipperBridge.INFO_BIPOLAR] != 0, label, value, text(value),
        if (named) (min..max).map(text) else null,
    )
}

// One strip, as the screen shows it.
class StripModel(
    val strip: Int,
    val engine: Int,
    val preset: Int,
    val channel: Int,
    val octave: Int,
    val params: List<ParamState>,
    val destOk: BooleanArray = BooleanArray(0),   // per matrix destination value: it acts on this engine
) {
    fun value(i: Int) = params.getOrNull(i)?.value ?: 0

    companion object {
        fun read(strip: Int): StripModel {
            val n = ClipperBridge.paramCount()
            val params = (0 until n).map { i ->
                state(ClipperBridge.paramInfo(strip, i), ClipperBridge.paramLabel(strip, i), ClipperBridge.get(strip, i)) {
                    ClipperBridge.paramText(strip, i, it)
                }
            }
            return StripModel(
                strip, ClipperBridge.engine(strip), ClipperBridge.preset(strip), ClipperBridge.channel(strip),
                ClipperBridge.octave(strip), params, BooleanArray(15) { ClipperBridge.modDestOk(strip, it) },
            )
        }
    }
}

// The master: volume, tempo, tuning and the master effects.
class MasterModel(val params: List<ParamState>) {
    companion object {
        fun read(): MasterModel =
            MasterModel((0 until ClipperBridge.masterCount()).map { i ->
                state(ClipperBridge.masterInfo(i), ClipperBridge.masterLabel(i), ClipperBridge.masterGet(i)) {
                    ClipperBridge.masterText(i, it)
                }
            })
    }
}

// Full names for the readout and the panels (the firmware's labels are short: "PIT" is the LFO's or the envelope's
// pitch depending on where it sits). Keys not here show the firmware's label; E0-E7 always do (the engine's names).
val FULL_NAMES = mapOf(
    "LEVEL" to "LEVEL", "PAN" to "PAN", "MUTE" to "MUTE",
    "ATK" to "ATTACK", "DEC" to "DECAY", "SUS" to "SUSTAIN", "REL" to "RELEASE",
    "ENV_FLT" to "ENV → FILTER", "ENV_PIT" to "ENV → PITCH", "ENV_SHP" to "ENV → SHAPE", "VEL_FLT" to "VELOCITY → FILTER",
    "LFO_RATE" to "LFO 1 RATE", "LFO_WAVE" to "LFO 1 WAVE", "LFO_PHASE" to "LFO 1 PHASE", "LFO_FADE" to "LFO 1 FADE IN",
    "LFO_PIT" to "LFO 1 → PITCH", "LFO_FLT" to "LFO 1 → FILTER", "LFO_SHP" to "LFO 1 → SHAPE", "LFO_AMP" to "LFO 1 → LEVEL",
    "L2_RATE" to "LFO 2 RATE", "L2_WAVE" to "LFO 2 WAVE", "L2_MODE" to "LFO 2 MODE",
    "L3_RATE" to "LFO 3 RATE", "L3_WAVE" to "LFO 3 WAVE", "L3_MODE" to "LFO 3 MODE",
    "E2_ATK" to "ENV 2 ATTACK", "E2_DEC" to "ENV 2 DECAY", "E2_SUS" to "ENV 2 SUSTAIN", "E2_REL" to "ENV 2 RELEASE",
    "E2_LOOP" to "ENV 2 LOOP",
    "ARP_MODE" to "ARP", "ARP_RATE" to "ARP RATE", "ARP_OCT" to "ARP OCTAVES", "ARP_GATE" to "ARP GATE",
    "ARP_SWING" to "ARP SWING", "ARP_PROB" to "ARP PROBABILITY", "ARP_HOLD" to "ARP HOLD", "ARP_ORDER" to "ARP ORDER",
    "SPICE" to "SPICE", "DICE" to "DICE", "ARP_LOOP" to "ARP LOOP",
    "DIST" to "DISTORTION", "CHORUS" to "CHORUS SEND", "DELAY" to "DELAY SEND", "REVERB" to "REVERB SEND",
    "FILTER" to "DJ FILTER", "FMODEL" to "FILTER MODEL",
    "VOICE" to "VOICE MODE", "GLIDE" to "GLIDE", "GLIDE_MODE" to "GLIDE MODE", "PRIO" to "NOTE PRIORITY",
    "ALLOC" to "VOICE ALLOCATION", "DETUNE" to "UNISON DETUNE", "SPREAD" to "STEREO SPREAD", "VINTAGE" to "VINTAGE",
    "MW_DST" to "MOD WHEEL →", "AT_DST" to "PRESSURE →",
    "INS_TYPE" to "INSERT", "INS_A" to "INSERT A", "INS_B" to "INSERT B", "INS_C" to "INSERT C", "INS_MIX" to "INSERT MIX",
    "MS_RATE" to "MOD SEQ RATE", "MS_LEN" to "MOD SEQ LENGTH", "MS_SMTH" to "MOD SEQ SMOOTH", "MS_START" to "MOD SEQ START",
    "VOLUME" to "VOLUME", "TEMPO" to "TEMPO", "SYNC" to "CLOCK", "FINE_TUNE" to "FINE TUNE", "TUNE_SYS" to "TUNING",
    "TUNE_ROOT" to "TUNING ROOT", "TUNE_A4" to "A4", "BEND_RANGE" to "BEND RANGE",
    "DLY_TIME" to "DELAY TIME", "DLY_FDBK" to "DELAY FEEDBACK", "DLY_COLOR" to "DELAY COLOUR", "DLY_MIX" to "DELAY LEVEL",
    "DLY_MODE" to "DELAY MODE", "REV_TYPE" to "REVERB TYPE", "REV_SIZE" to "REVERB SIZE", "REV_DAMP" to "REVERB DAMPING",
    "REV_PRE" to "REVERB PRE-DELAY", "CHO_RATE" to "CHORUS RATE", "CHO_DEPTH" to "CHORUS DEPTH",
    "EQ_LOW" to "EQ LOW", "EQ_MID" to "EQ MID", "EQ_HIGH" to "EQ HIGH", "COMP" to "COMPRESSOR",
    "DJ_FILTER" to "DJ FILTER", "DUST" to "DUST",
)

// The full name of a key (the matrix slots by number), else the firmware's label.
fun fullName(key: String, label: String): String {
    FULL_NAMES[key]?.let { return it }
    val m = Regex("M(\\d+)_(SRC|DST|AMT)").matchEntire(key)
    if (m != null) {
        val what = when (m.groupValues[2]) { "SRC" -> "SOURCE"; "DST" -> "DESTINATION"; else -> "AMOUNT" }
        return "MOD ${m.groupValues[1]} $what"
    }
    return label                     // MAC1-4 and E0-E7: the engine's own names
}
