// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.assist

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.util.TypedValue
import android.widget.ScrollView
import android.widget.TextView
import com.armsx2.ScreenTranslator
import com.armsx2.i18n.I18n
import com.armsx2.runtime.MainActivityRuntime
import com.armsx2.ui.WelcomeBanner
import java.io.File

/** Per-game key: the serial, else the title. */
internal fun gameKey(): String? {
    val g = MainActivityRuntime.currentGame.value ?: return null
    val k = g.serial?.takeIf { it.isNotBlank() } ?: g.title.takeIf { it.isNotBlank() } ?: return null
    return k.replace(Regex("""[/\\:*?"<>|\s]"""), "_")
}

internal fun gameTitle(): String =
    MainActivityRuntime.currentGame.value?.let { it.displayTitle(true).ifBlank { it.title } } ?: ""

internal fun showText(activity: Activity, title: String, text: String) {
    val pad = (16 * activity.resources.displayMetrics.density).toInt()
    val view = TextView(activity).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
        setLineSpacing(0f, 1.2f)
        setTextIsSelectable(true)
        setPadding(pad, pad, pad, pad)
    }
    AlertDialog.Builder(activity)
        .setTitle(title)
        .setView(ScrollView(activity).apply { addView(view) })
        .setPositiveButton(I18n.get("translate.continue")) { _, _ -> }
        .setOnDismissListener { MainActivityRuntime.resume() }
        .show()
}

/**
 * Nebula X2: every new screen translation is appended to a per-game story log, so "Story so far"
 * can summarise it when the player comes back. Plain text, local only, capped in size.
 */
object StoryLog {
    private const val MAX_BYTES = 60_000

    private fun file(context: Context, key: String) =
        File(context.filesDir, "story").apply { mkdirs() }.let { File(it, "$key.txt") }

    fun add(context: Context, text: String) {
        val key = gameKey() ?: return
        val t = text.trim()
        if (t.isEmpty() || t == I18n.get("translate.noText")) return
        runCatching {
            val f = file(context, key)
            f.appendText("[" + java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date()) + "]\n" + t + "\n\n")
            if (f.length() > MAX_BYTES) {
                val keep = f.readText().takeLast(MAX_BYTES * 3 / 4)
                f.writeText(keep.substring(keep.indexOf('[').coerceAtLeast(0)))
            }
        }
    }

    fun has(context: Context): Boolean = gameKey()?.let { file(context, it).length() > 0 } == true

    /** At game start: point the player at the recap when there is something to recap. */
    @Volatile private var hinted: String? = null

    fun onGameStarted(context: Context) {
        // onVmRunning also fires on every unpause: hint once per game.
        val key = gameKey() ?: return
        if (hinted == key) return
        hinted = key
        if (has(context)) WelcomeBanner.show(I18n.get("recap.hint"))
    }

    fun showRecap(activity: Activity) {
        val key = gameKey()
        val log = key?.let { file(activity, it) }?.takeIf { it.length() > 0 }?.readText()
        if (log == null) {
            WelcomeBanner.show(I18n.get("recap.empty"))
            return
        }
        MainActivityRuntime.userHeldPause.value = true
        MainActivityRuntime.pause()
        WelcomeBanner.show(I18n.get("recap.working"))
        kotlin.concurrent.thread(isDaemon = true, name = "story-recap") {
            val text = runCatching {
                ScreenTranslator.complete(
                    activity,
                    """
                    You recap a video game's story for a Thai player returning after a break.
                    The game is: ${gameTitle()}. Below are the Thai translations of the screens they read, oldest first.
                    Write in Thai: a short recap (5 to 8 bullet points) of what has happened so far, the main characters,
                    and finally one line starting with "เป้าหมายตอนนี้:" saying what they were doing most recently.
                    Use only what is in the log; do not invent events.
                    """.trimIndent(),
                    log.takeLast(6_000),
                )
            }.getOrElse { I18n.get("translate.failed").replace("{error}", it.message ?: it.javaClass.simpleName) }
            activity.runOnUiThread { showText(activity, I18n.get("recap.title"), text.ifBlank { I18n.get("recap.empty") }) }
        }
    }

    fun clear(context: Context) {
        gameKey()?.let { file(context, it).delete() }
    }
}
