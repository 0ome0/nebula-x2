// SPDX-License-Identifier: GPL-3.0+
package com.armsx2

import android.content.Context
import android.graphics.Bitmap
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * MatePad fork: remembers screen translations so the same screen is never sent to the API twice.
 *
 * The translator sends an image, not text, so the cache is keyed on the picture: a 128×72 greyscale
 * thumbnail of the frame. Two frames are "the same screen" when almost every thumbnail pixel is
 * within a small tolerance: compression noise and a blinking cursor pass, while a new line of
 * dialogue changes far more pixels than the tolerance allows and misses (an API call, never a wrong
 * answer). Kept on device in the app's files, newest [MAX_ENTRIES] only.
 */
object TranslationCache {
    private const val W = 128
    private const val H = 72
    private const val MAX_ENTRIES = 500
    /** A pixel counts as different past this many grey levels. */
    private const val PIXEL_TOLERANCE = 16
    /** At most this many different pixels (0.2 %) still match. */
    private const val MAX_DIFFERENT = W * H / 500

    private class Entry(val file: File, val thumb: ByteArray, val text: String)

    private val lock = Any()
    private var entries: MutableList<Entry>? = null

    private fun dir(context: Context) = File(context.filesDir, "translate_cache").apply { mkdirs() }

    fun thumbnail(bmp: Bitmap): ByteArray {
        val small = Bitmap.createScaledBitmap(bmp, W, H, true)
        val px = IntArray(W * H)
        small.getPixels(px, 0, W, 0, 0, W, H)
        return ByteArray(W * H) { i ->
            val c = px[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            ((r * 299 + g * 587 + b * 114) / 1000).toByte()
        }
    }

    private fun load(context: Context): MutableList<Entry> {
        entries?.let { return it }
        val list = dir(context).listFiles()?.sortedBy { it.lastModified() }?.mapNotNull { f ->
            runCatching {
                DataInputStream(f.inputStream().buffered()).use { inp ->
                    val thumb = ByteArray(W * H).also { inp.readFully(it) }
                    Entry(f, thumb, inp.readUTF())
                }
            }.getOrNull()
        }?.toMutableList() ?: mutableListOf()
        entries = list
        return list
    }

    private fun same(a: ByteArray, b: ByteArray): Boolean {
        var different = 0
        for (i in a.indices) {
            val d = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (d > PIXEL_TOLERANCE || d < -PIXEL_TOLERANCE) {
                if (++different > MAX_DIFFERENT) return false
            }
        }
        return true
    }

    fun find(context: Context, thumb: ByteArray): String? = synchronized(lock) {
        val hit = load(context).lastOrNull { same(it.thumb, thumb) } ?: return null
        hit.file.setLastModified(System.currentTimeMillis())
        hit.text
    }

    fun put(context: Context, thumb: ByteArray, text: String) = synchronized(lock) {
        val list = load(context)
        val f = File(dir(context), "t_${System.currentTimeMillis()}.bin")
        runCatching {
            DataOutputStream(f.outputStream().buffered()).use { out ->
                out.write(thumb)
                // writeUTF caps at 64 KB; a screen's translation is far below that.
                out.writeUTF(text.take(20_000))
            }
            list.add(Entry(f, thumb, text))
            while (list.size > MAX_ENTRIES) list.removeAt(0).file.delete()
        }
    }

    fun clear(context: Context) = synchronized(lock) {
        dir(context).listFiles()?.forEach { it.delete() }
        entries = mutableListOf()
    }

    fun size(context: Context): Int = synchronized(lock) { load(context).size }
}
