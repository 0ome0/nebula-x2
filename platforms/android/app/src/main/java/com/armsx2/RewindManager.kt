// SPDX-License-Identifier: GPL-3.0+
package com.armsx2

import android.content.Context
import androidx.core.content.edit
import com.armsx2.i18n.I18n
import com.armsx2.runtime.MainActivityRuntime
import com.armsx2.ui.WelcomeBanner
import kr.co.iefriends.pcsx2.NativeApp
import java.io.File

/**
 * MatePad fork: rewind.
 *
 * PCSX2 has no frame-by-frame rewind (a PS2 state is tens of MB; keeping one per frame is out of
 * reach on a tablet). Instead this keeps a short ring of snapshots, one every [intervalSec] seconds,
 * in the app cache, and Rewind loads the snapshot before the most recent one; pressing again steps
 * further back. With the defaults (every 5 s, 6 kept) that reaches back about 30 seconds: enough to
 * undo a missed jump or a lost fight.
 *
 * Each snapshot is a normal save-state write, so it costs a short hitch; it is OFF by default and
 * the interval is a setting. Snapshots never touch the player's numbered slots or autosave
 * (NativeApp.saveStateToPath), and they are thrown away when the game closes.
 */
object RewindManager {
    private const val PREF_ON = "rewind.enabled"
    private const val PREF_INTERVAL = "rewind.intervalSec"
    private const val KEEP = 6

    val enabled = androidx.compose.runtime.mutableStateOf(false)
    val intervalSec = androidx.compose.runtime.mutableIntStateOf(5)

    @Volatile private var worker: Thread? = null
    private val lock = Any()
    /** Newest last. */
    private val ring = ArrayDeque<File>()
    /** How far back the next Rewind goes (reset whenever a new snapshot lands). */
    private var stepBack = 1
    @Volatile private var pauseCapture = false

    fun load() {
        val p = MainActivityRuntime.prefs
        enabled.value = p.getBoolean(PREF_ON, false)
        intervalSec.intValue = p.getInt(PREF_INTERVAL, 5).coerceIn(2, 30)
    }

    fun setEnabled(context: Context, on: Boolean) {
        enabled.value = on
        MainActivityRuntime.prefs.edit { putBoolean(PREF_ON, on) }
        if (on) start(context) else stop()
    }

    fun setInterval(sec: Int) {
        intervalSec.intValue = sec.coerceIn(2, 30)
        MainActivityRuntime.prefs.edit { putInt(PREF_INTERVAL, intervalSec.intValue) }
    }

    private fun dir(context: Context) = File(context.cacheDir, "rewind").apply { mkdirs() }

    /** Called when a game starts (and when the switch is turned on mid-game). */
    fun start(context: Context) {
        if (!enabled.value || worker?.isAlive == true) return
        val app = context.applicationContext
        worker = kotlin.concurrent.thread(isDaemon = true, name = "armsx2-rewind") {
            var counter = 0L
            try {
                while (enabled.value && !Thread.currentThread().isInterrupted) {
                    Thread.sleep(intervalSec.intValue * 1000L)
                    if (pauseCapture) continue
                    // Only a game that is actually moving: a paused game has nothing new to keep,
                    // and a state written while a menu is up would rewind into the menu's pause.
                    if (MainActivityRuntime.eState.value != EmuState.RUNNING) continue
                    if (runCatching { NativeApp.isMemcardBusy() }.getOrDefault(true)) continue
                    val f = File(dir(app), "r_${counter++}.p2s")
                    val ok = runCatching { NativeApp.saveStateToPath(f.absolutePath) }.getOrDefault(false)
                    if (!ok) { f.delete(); continue }
                    synchronized(lock) {
                        ring.addLast(f)
                        while (ring.size > KEEP) ring.removeFirst().delete()
                        stepBack = 1
                    }
                }
            } catch (_: InterruptedException) {
            }
        }
    }

    fun stop() {
        worker?.interrupt()
        worker = null
    }

    /** Game closed: throw the snapshots away (they belong to that session). The worker keeps
     *  running; it only captures while a game runs. */
    fun onGameStopped(context: Context) {
        clear(context)
    }

    private fun clear(context: Context) {
        synchronized(lock) {
            ring.clear()
            stepBack = 1
        }
        dir(context).listFiles()?.forEach { it.delete() }
    }

    /** The Rewind hotkey / menu button. */
    fun rewind() {
        if (!enabled.value) {
            WelcomeBanner.show(I18n.get("rewind.off"))
            return
        }
        val target: File
        val secondsBack: Int
        synchronized(lock) {
            // ring.last() is the newest snapshot, at most one interval old; stepping back from it
            // means at least one full interval of rewind, which is what a player expects.
            val idx = ring.size - 1 - stepBack
            if (idx < 0) {
                WelcomeBanner.show(I18n.get("rewind.empty"))
                return
            }
            target = ring.elementAt(idx)
            secondsBack = (stepBack + 1) * intervalSec.intValue
        }
        kotlin.concurrent.thread(name = "armsx2-rewind-load") {
            pauseCapture = true
            try {
                var r = runCatching { NativeApp.loadStateFromFile(target.absolutePath) }.getOrDefault(-1)
                var tries = 0
                while (r == 0 && tries++ < 20) {
                    Thread.sleep(100)
                    r = runCatching { NativeApp.loadStateFromFile(target.absolutePath) }.getOrDefault(-1)
                }
                if (r == 1) synchronized(lock) {
                    // The snapshots after the one just loaded are a future that no longer happened:
                    // drop them, so the next Rewind steps back from here, never forward.
                    while (ring.isNotEmpty() && ring.last() != target) ring.removeLast().delete()
                    stepBack = 1
                }
                WelcomeBanner.show(
                    if (r == 1) I18n.get("rewind.done").replace("{sec}", secondsBack.toString())
                    else I18n.get("rewind.failed"),
                )
            } finally {
                // Give the player a moment before the next snapshot, so a second Rewind press
                // still steps back from where the first one landed.
                Thread.sleep(1500)
                pauseCapture = false
            }
        }
    }
}
