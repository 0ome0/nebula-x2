// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.translate

import android.content.Context
import android.graphics.Bitmap

/**
 * MatePad fork: the on-device vision-language model (Qwen-VL GGUF through llama.cpp, libqwenvl.so).
 * CPU only, so the GPU stays with the emulator. Loaded for one request and freed right after, so its
 * ~2 GB of memory is only held while the game is paused for a translation.
 */
object LocalVlm {
    /** Long side of the image handed to the model: enough for game text, small enough to be quick. */
    private const val MAX_SIDE = 896

    private val libLoaded: Boolean by lazy { runCatching { System.loadLibrary("qwenvl") }.isSuccess }

    fun available(): Boolean = libLoaded

    /** Blocking; call off the main thread. Throws IOException with a readable message on failure. */
    fun translate(context: Context, src: Bitmap, system: String, user: String, maxTokens: Int = 512): String {
        if (!libLoaded) throw java.io.IOException("on-device translator is not built into this app")
        val model = LocalModel.current(context)
        if (!model.isDownloaded(context)) throw java.io.IOException("model not downloaded")
        val scale = MAX_SIDE.toFloat() / maxOf(src.width, src.height)
        val bmp = if (scale < 1f) {
            Bitmap.createScaledBitmap(src, (src.width * scale).toInt().coerceAtLeast(1), (src.height * scale).toInt().coerceAtLeast(1), true)
        } else src
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val rgb = ByteArray(w * h * 3)
        for (i in px.indices) {
            val c = px[i]
            rgb[i * 3] = (c shr 16).toByte()
            rgb[i * 3 + 1] = (c shr 8).toByte()
            rgb[i * 3 + 2] = c.toByte()
        }
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 8).let { if (it > 4) 4 else it }
        val handle = nativeLoad(model.modelFile(context).absolutePath, model.mmprojFile(context).absolutePath, threads)
        try {
            return nativeRun(handle, rgb, w, h, system, user, maxTokens).trim()
        } finally {
            nativeFree(handle)
        }
    }

    /** Text only (no picture): for the story recap and the vocabulary book. Blocking. */
    fun complete(context: Context, system: String, user: String, maxTokens: Int = 700): String {
        if (!libLoaded) throw java.io.IOException("on-device translator is not built into this app")
        val model = LocalModel.current(context)
        if (!model.isDownloaded(context)) throw java.io.IOException("model not downloaded")
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val handle = nativeLoad(model.modelFile(context).absolutePath, model.mmprojFile(context).absolutePath, threads)
        try {
            return nativeRun(handle, ByteArray(0), 0, 0, system, user, maxTokens).trim()
        } finally {
            nativeFree(handle)
        }
    }

    fun cancel() {
        if (libLoaded) runCatching { nativeCancel() }
    }

    @JvmStatic private external fun nativeLoad(model: String, mmproj: String, threads: Int): Long
    @JvmStatic private external fun nativeRun(handle: Long, rgb: ByteArray, w: Int, h: Int, system: String, user: String, maxTokens: Int): String
    @JvmStatic private external fun nativeCancel()
    @JvmStatic private external fun nativeFree(handle: Long)
}
