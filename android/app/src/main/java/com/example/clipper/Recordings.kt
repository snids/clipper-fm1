// SPDX-License-Identifier: GPL-3.0-only
// Recordings.kt
// Recording what plays (all four strips and the master effects, as heard) to WAV files: 24 bit, stereo, 44.1 kHz,
// in the app's own storage (recordings/). From the list a recording can be played, shared (to another app: Drive,
// mail, a DAW), saved to a folder of the tablet (Downloads ...), renamed or deleted.
package com.example.clipper

import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Recordings {
    private var current: File? = null
    private var player: MediaPlayer? = null
    var playing: String? = null
        private set

    fun dir(context: Context) = File(context.applicationContext.filesDir, "recordings").apply { mkdirs() }

    fun list(context: Context): List<File> =
        (dir(context).listFiles() ?: emptyArray()).filter { it.name.endsWith(".wav") }.sortedByDescending { it.lastModified() }

    val recording: Boolean get() = current != null

    // The seconds recorded so far.
    fun seconds(): Long = ClipperBridge.recFrames() / 44100

    // Starts a new recording; false if the file could not be made.
    fun start(context: Context): Boolean {
        if (current != null) return true
        val stamp = SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(Date())
        val f = File(dir(context), "CLIPPER $stamp.wav")
        if (!ClipperBridge.recStart(f.absolutePath)) return false
        current = f
        return true
    }

    // Stops and completes the file; its name, or null when nothing was recorded (an empty file is removed).
    fun stop(): String? {
        val f = current ?: return null
        current = null
        val frames = ClipperBridge.recStop()
        if (frames <= 0) {
            f.delete()
            return null
        }
        return f.nameWithoutExtension
    }

    fun delete(f: File) {
        if (playing == f.name) stopPlaying()
        f.delete()
    }

    fun rename(f: File, to: String): Boolean {
        val dest = File(f.parentFile, "${Patches.clean(to)}.wav")
        return !dest.exists() && f.renameTo(dest)
    }

    // Plays a recording through the same output (over the synth); again: stops it.
    fun togglePlay(f: File, done: () -> Unit) {
        if (playing == f.name) {
            stopPlaying()
            done()
            return
        }
        stopPlaying()
        try {
            player = MediaPlayer().apply {
                setDataSource(f.absolutePath)
                setOnCompletionListener {
                    stopPlaying()
                    done()
                }
                prepare()
                start()
            }
            playing = f.name
        } catch (e: Exception) {
            Log.w("Clipper", "could not play ${f.name}", e)
            stopPlaying()
        }
        done()
    }

    fun stopPlaying() {
        player?.release()
        player = null
        playing = null
    }

    // To another app (the share sheet).
    fun share(context: Context, f: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", f)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "audio/wav"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, f.nameWithoutExtension))
    }

    // A copy into a file the user chose (a folder of the tablet).
    fun copyTo(context: Context, f: File, uri: Uri): Boolean = try {
        context.contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } } != null
    } catch (e: Exception) {
        Log.w("Clipper", "could not save ${f.name}", e)
        false
    }
}
