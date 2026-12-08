// SPDX-License-Identifier: GPL-3.0-only
// Engine.kt
// Starts and stops the synth, keeps its state in a file, and runs the slow calls on a thread of their own.
package com.example.clipper

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

object Engine {
    private const val TAG = "Clipper"
    private const val STATE_FILE = "state.bin"

    // One thread for every call that can take a while (new sounds, engines, the state), in the order they were asked.
    private val control = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "clipper-control") }
    private val main = Handler(Looper.getMainLooper())
    private var ticker: ScheduledFuture<*>? = null

    // Who needs the sound: the screen, and the MIDI service while another app is connected to it.
    private var users = 0
    private var loaded = false

    // Runs on the control thread.
    fun post(task: () -> Unit) {
        control.execute {
            try {
                task()
            } catch (e: Throwable) {
                Log.e(TAG, "control task failed", e)
            }
        }
    }

    // Runs on the control thread, then hands its result to the UI thread.
    fun <T> post(task: () -> T, then: (T) -> Unit) {
        post {
            val result = task()
            main.post { then(result) }
        }
    }

    // A user needs the sound: start it (the first time, with the state left last time).
    @Synchronized
    fun acquire(context: Context) {
        users++
        if (users > 1) {
            return
        }
        val dir = context.applicationContext.filesDir
        post {
            ClipperBridge.start()
            if (!loaded) {
                loaded = true
                Slots.restore(dir)                // (first: the state's sounds may play them)
                val f = File(dir, STATE_FILE)
                if (f.exists()) {
                    val ok = ClipperBridge.loadState(f.readBytes())
                    Log.i(TAG, if (ok) "state loaded" else "state file not usable: starting fresh")
                }
            }
        }
        // The firmware's main-loop services: WAVE's tables, FM6's patches, program changes.
        ticker = control.scheduleWithFixedDelay({
            try {
                ClipperBridge.tick()
            } catch (e: Throwable) {
                Log.e(TAG, "tick failed", e)
            }
        }, 10, 10, TimeUnit.MILLISECONDS)
    }

    // A user is done: save, and stop the sound when nobody needs it.
    @Synchronized
    fun release(context: Context) {
        if (users == 0) {
            return
        }
        users--
        save(context)
        if (users == 0) {
            ticker?.cancel(false)
            ticker = null
            post { ClipperBridge.stop() }
        }
    }

    // The whole setup to the state file, written whole or not at all.
    fun save(context: Context) {
        val dir = context.applicationContext.filesDir
        post {
            val data = ClipperBridge.saveState() ?: return@post
            val tmp = File(dir, "$STATE_FILE.tmp")
            tmp.writeBytes(data)
            if (!tmp.renameTo(File(dir, STATE_FILE))) {
                Log.w(TAG, "could not save the state")
            }
        }
    }
}
