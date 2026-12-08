// SPDX-License-Identifier: GPL-3.0-only
// Slots.kt
// The four user slots, USR1-USR4: a WAV file from the tablet becomes a sample (SAMPLE's SET, GRAIN's SRC) or a
// wavetable (WAVE's TABL). The core converts it (clipper_slots.c); the slots are kept as files in the app's own
// storage (slots/slotN.bin) and put back at the next start, as the FM-1 keeps them in flash. One set for the app:
// loading a setup or INITIALIZE leaves them as they are.
package com.example.clipper

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import java.io.File

object Slots {
    const val COUNT = 4
    private const val MAX_FILE = 64 * 1024 * 1024        // a WAV larger than this is not read

    // What a slot holds, as the page shows it.
    data class Info(val kind: Int, val name: String, val secondsX10: Int, val loop: Boolean, val root: Int)

    private fun dir(base: File) = File(base, "slots").apply { mkdirs() }
    private fun file(base: File, k: Int) = File(dir(base), "slot${k + 1}.bin")

    // Control thread, at the start (before the state: its sounds may play the slots).
    fun restore(base: File) {
        for (k in 0 until COUNT) {
            val f = file(base, k)
            if (f.exists()) {
                val r = ClipperBridge.slotLoad(k, f.readBytes())
                if (r != 0) Log.w("Clipper", "slot ${k + 1}: its file is not usable ($r)")
            }
        }
    }

    // Control thread: the slot as it is now, to its file (or the file gone, for an empty slot).
    private fun keep(base: File, k: Int) {
        val f = file(base, k)
        val image = ClipperBridge.slotSave(k)
        if (image == null) {
            f.delete()
            return
        }
        val tmp = File(dir(base), "slot${k + 1}.tmp")
        tmp.writeBytes(image)
        if (!tmp.renameTo(f)) Log.w("Clipper", "slot ${k + 1}: could not keep it")
    }

    // Control thread.
    fun info(k: Int) = Info(ClipperBridge.slotKind(k), ClipperBridge.slotName(k), ClipperBridge.slotSecondsX10(k),
        ClipperBridge.slotLoop(k), ClipperBridge.slotRoot(k))

    // A file's name as the picker gives it ("pad_C3.wav": its note is the sample's root).
    fun displayName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0) c.getString(i)?.let { return it }
            }
        }
        return uri.lastPathSegment ?: "SAMPLE"
    }

    // The file at uri into slot k (as a sample or a wavetable); done(message) on the UI thread.
    fun import(context: Context, k: Int, uri: Uri, kind: Int, loop: Boolean, done: (String) -> Unit) {
        val app = context.applicationContext
        val base = app.filesDir
        val name = displayName(app, uri)
        Engine.post({
            val data = try {
                app.contentResolver.openInputStream(uri)?.use { s ->
                    val b = s.readBytes()
                    if (b.size > MAX_FILE) null else b
                }
            } catch (e: Exception) {
                Log.w("Clipper", "could not read $uri", e)
                null
            }
            if (data == null) {
                "could not read $name (too large, or not readable)"
            } else {
                val r = ClipperBridge.slotImport(k, data, name, kind, loop)
                if (r >= 0) keep(base, k)
                val what = if (kind == ClipperBridge.SLOT_WAVETABLE) "wavetable" else "sample"
                when (r) {
                    0 -> "USR${k + 1}: $name loaded as a $what"
                    1 -> "USR${k + 1}: $name loaded as a sample, shortened to the first 7.4 s (a slot's room)"
                    -1 -> "$name: not a WAV file this can read (PCM 8-32 bit or float)"
                    -2 -> "$name: not a wavetable (single cycles of 256 to 2048 points, or one cycle)"
                    -3 -> "the user slots cannot be used on this tablet"
                    -4 -> "$name: too short"
                    -5 -> "$name: too large for the memory"
                    else -> "$name: refused ($r)"
                }
            }
        }, done)
    }

    fun set(context: Context, k: Int, root: Int, loop: Boolean, done: () -> Unit) {
        val base = context.applicationContext.filesDir
        Engine.post({
            if (ClipperBridge.slotSet(k, root, loop) == 0) keep(base, k)
        }) { done() }
    }

    fun clear(context: Context, k: Int, done: () -> Unit) {
        val base = context.applicationContext.filesDir
        Engine.post({
            ClipperBridge.slotClear(k)
            keep(base, k)
        }) { done() }
    }
}
