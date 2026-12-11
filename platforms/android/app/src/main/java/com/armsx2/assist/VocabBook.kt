// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.assist

import android.app.Activity
import android.content.Context
import com.armsx2.i18n.I18n
import com.armsx2.runtime.MainActivityRuntime
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Nebula X2: a per-game Japanese word book. Filled by "Words on screen" (the VOCAB mode of the
 * screen AI), kept locally, one entry per word, with how often it has been seen.
 */
object VocabBook {
    data class Word(val jp: String, val reading: String, val thai: String, val seen: Int)

    private fun file(context: Context, key: String) =
        File(context.filesDir, "vocab").apply { mkdirs() }.let { File(it, "$key.json") }

    private fun load(context: Context, key: String): MutableList<Word> = runCatching {
        val a = JSONArray(file(context, key).readText())
        MutableList(a.length()) { i ->
            a.getJSONObject(i).let { Word(it.getString("jp"), it.optString("r"), it.optString("th"), it.optInt("n", 1)) }
        }
    }.getOrElse { mutableListOf() }

    private fun save(context: Context, key: String, words: List<Word>) {
        val a = JSONArray()
        words.forEach { a.put(JSONObject().put("jp", it.jp).put("r", it.reading).put("th", it.thai).put("n", it.seen)) }
        file(context, key).writeText(a.toString())
    }

    /** Parse "日本語 | reading | ไทย" lines from the model and merge them in. */
    fun addFrom(context: Context, text: String) {
        val key = gameKey() ?: return
        val words = load(context, key)
        text.lines().forEach { line ->
            val parts = line.trim().trimStart('-', '•', '*', ' ').split('|').map { it.trim() }
            if (parts.size < 3 || parts[0].isEmpty() || parts[2].isEmpty()) return@forEach
            if (!parts[0].any { Character.UnicodeBlock.of(it).let { b -> b == Character.UnicodeBlock.HIRAGANA || b == Character.UnicodeBlock.KATAKANA || b == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS } }) return@forEach
            val i = words.indexOfFirst { it.jp == parts[0] }
            if (i >= 0) words[i] = words[i].copy(seen = words[i].seen + 1)
            else words += Word(parts[0], parts[1], parts[2], 1)
        }
        save(context, key, words)
    }

    fun show(activity: Activity) {
        val key = gameKey()
        val words = key?.let { load(activity, it) }.orEmpty().sortedByDescending { it.seen }
        MainActivityRuntime.userHeldPause.value = true
        MainActivityRuntime.pause()
        val body = if (words.isEmpty()) I18n.get("vocab.empty")
        else words.joinToString("\n") { w ->
            "${w.jp}  (${w.reading})\n   ${w.thai}" + if (w.seen > 1) "   ×${w.seen}" else ""
        }
        showText(activity, I18n.get("vocab.book") + if (words.isEmpty()) "" else " (${words.size})", body)
    }
}
