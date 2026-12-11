// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.assist

import android.content.Context
import com.armsx2.i18n.I18n
import com.armsx2.ui.WelcomeBanner
import kr.co.iefriends.pcsx2.NativeApp
import java.io.File

/**
 * Nebula X2 practice mode: set a checkpoint (say, at a boss door) and retry from it with one press
 * as often as you like, with a try counter. The checkpoint is its own save-state file per game,
 * never one of the player's numbered slots, and it survives closing the game.
 */
object PracticeMode {
    private fun file(context: Context): File? =
        gameKey()?.let { File(File(context.filesDir, "practice").apply { mkdirs() }, "$it.p2s") }

    private var tries = 0

    fun setCheckpoint(context: Context) {
        val f = file(context) ?: return
        kotlin.concurrent.thread(name = "practice-save") {
            val ok = runCatching { NativeApp.saveStateToPath(f.absolutePath) }.getOrDefault(false)
            tries = 0
            WelcomeBanner.show(I18n.get(if (ok) "practice.saved" else "practice.failed"))
        }
    }

    fun hasCheckpoint(context: Context) = file(context)?.isFile == true

    fun retry(context: Context) {
        val f = file(context)?.takeIf { it.isFile }
        if (f == null) {
            WelcomeBanner.show(I18n.get("practice.none"))
            return
        }
        kotlin.concurrent.thread(name = "practice-load") {
            var r = runCatching { NativeApp.loadStateFromFile(f.absolutePath) }.getOrDefault(-1)
            var n = 0
            while (r == 0 && n++ < 20) {
                Thread.sleep(100)
                r = runCatching { NativeApp.loadStateFromFile(f.absolutePath) }.getOrDefault(-1)
            }
            if (r == 1) tries++
            WelcomeBanner.show(
                if (r == 1) I18n.get("practice.retry").replace("{n}", (tries + 1).toString())
                else I18n.get("practice.failed"),
            )
        }
    }
}
