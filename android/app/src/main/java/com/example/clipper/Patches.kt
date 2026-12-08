// SPDX-License-Identifier: GPL-3.0-only
// Patches.kt (after Tonitor's)
// Saved patches, as files in the app's own storage:
//   patches/strip/NAME.clp   one strip's sound and settings (ClipperBridge.stripPatchSave)
//   patches/setup/NAME.cls   everything: the four strips (with their channels and octaves) and the master
// The calls that touch the synth run on the control thread (Engine.post); the file calls are small and run where called.
package com.example.clipper

import android.content.Context
import java.io.File

object Patches {
    enum class Kind(val dir: String, val ext: String) { STRIP("strip", "clp"), SETUP("setup", "cls") }

    // A patch in the list: its name, and for a strip patch the engine it plays.
    data class Entry(val name: String, val engine: Int?)

    private fun dir(context: Context, kind: Kind): File =
        File(context.applicationContext.filesDir, "patches/${kind.dir}").apply { mkdirs() }

    private fun file(context: Context, kind: Kind, name: String) = File(dir(context, kind), "$name.${kind.ext}")

    // A name as it can be kept: letters, digits, spaces and - _ . ( ) + #, at most 40 characters.
    fun clean(name: String): String =
        name.trim().map { c -> if (c.isLetterOrDigit() || c in " -_.()+#") c else '-' }.joinToString("").take(40).trim()

    fun exists(context: Context, kind: Kind, name: String) = file(context, kind, name).exists()

    fun list(context: Context, kind: Kind): List<Entry> =
        (dir(context, kind).listFiles() ?: emptyArray())
            .filter { it.isFile && it.extension == kind.ext }
            .map { f -> Entry(f.nameWithoutExtension, if (kind == Kind.STRIP) stripEngine(f) else null) }
            .sortedBy { it.name.lowercase() }

    // The engine of a strip patch (clipper_core.c: a 16-byte header, then the strip record, its engine first).
    private fun stripEngine(f: File): Int? =
        try {
            f.inputStream().use { s ->
                val head = ByteArray(17)
                if (s.read(head) == 17) head[16].toInt() and 0xFF else null
            }
        } catch (x: Exception) {
            null
        }

    fun delete(context: Context, kind: Kind, name: String) = file(context, kind, name).delete()

    fun rename(context: Context, kind: Kind, from: String, to: String): Boolean {
        val dst = file(context, kind, to)
        return !dst.exists() && file(context, kind, from).renameTo(dst)
    }

    private fun write(f: File, data: ByteArray) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeBytes(data)
        if (!tmp.renameTo(f)) {
            f.delete()
            tmp.renameTo(f)
        }
    }

    // Saves strip i; done(true) on the UI thread when written.
    fun saveStrip(context: Context, strip: Int, name: String, done: (Boolean) -> Unit) {
        val f = file(context, Kind.STRIP, name)
        Engine.post({
            val data = ClipperBridge.stripPatchSave(strip)
            if (data != null) write(f, data)
            data != null
        }, done)
    }

    // Loads a strip patch onto strip i (which keeps its MIDI channel, octave and mute).
    fun loadStrip(context: Context, strip: Int, name: String, done: (Boolean) -> Unit) {
        val f = file(context, Kind.STRIP, name)
        Engine.post({ f.exists() && ClipperBridge.stripPatchLoad(strip, f.readBytes()) }, done)
    }

    fun saveSetup(context: Context, name: String, done: (Boolean) -> Unit) {
        val f = file(context, Kind.SETUP, name)
        Engine.post({
            val state = ClipperBridge.saveState()
            if (state != null) write(f, state)
            state != null
        }, done)
    }

    fun loadSetup(context: Context, name: String, done: (Boolean) -> Unit) {
        val f = file(context, Kind.SETUP, name)
        Engine.post({ f.exists() && ClipperBridge.loadState(f.readBytes()) }, done)
    }
}
