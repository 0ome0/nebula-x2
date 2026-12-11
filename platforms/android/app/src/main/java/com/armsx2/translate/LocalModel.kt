// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.translate

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL

/**
 * MatePad fork: the on-device translation models, downloaded inside the app (never shipped in the
 * APK) from the model makers' official Hugging Face repositories, into the app's private storage.
 * Downloads resume where they stopped (HTTP Range), and a file only gets its final name once complete.
 */
enum class LocalModel(
    val id: String,
    val label: String,
    private val repo: String,
    private val modelName: String,
    private val mmprojName: String,
    val approxMb: Int,
) {
    QWEN3_VL_4B(
        "qwen3vl-4b", "Qwen3-VL 4B (recommended)", "Qwen/Qwen3-VL-4B-Instruct-GGUF",
        "Qwen3VL-4B-Instruct-Q4_K_M.gguf", "mmproj-Qwen3VL-4B-Instruct-Q8_0.gguf", 2950,
    ),
    QWEN3_VL_2B(
        "qwen3vl-2b", "Qwen3-VL 2B (faster, less accurate)", "Qwen/Qwen3-VL-2B-Instruct-GGUF",
        "Qwen3VL-2B-Instruct-Q4_K_M.gguf", "mmproj-Qwen3VL-2B-Instruct-Q8_0.gguf", 1550,
    ),
    ;

    private fun dir(c: Context) = File(c.filesDir, "models/$id")
    fun modelFile(c: Context) = File(dir(c), modelName)
    fun mmprojFile(c: Context) = File(dir(c), mmprojName)
    fun isDownloaded(c: Context) = modelFile(c).isFile && mmprojFile(c).isFile
    fun sizeOnDiskMb(c: Context): Int = ((dir(c).listFiles()?.sumOf { it.length() } ?: 0L) / (1024 * 1024)).toInt()
    fun delete(c: Context) { dir(c).deleteRecursively() }

    private fun url(name: String) = "https://huggingface.co/$repo/resolve/main/$name?download=true"

    companion object {
        private const val PREF = "translate.localModel"

        fun current(c: Context): LocalModel {
            val id = com.armsx2.runtime.MainActivityRuntime.prefs.getString(PREF, null)
            return entries.firstOrNull { it.id == id } ?: QWEN3_VL_4B
        }

        fun select(m: LocalModel) {
            com.armsx2.runtime.MainActivityRuntime.prefs.edit().putString(PREF, m.id).apply()
        }

        // ---- download state, observed by the settings screen ----
        val downloading = mutableStateOf<LocalModel?>(null)
        val progress = mutableStateOf(0f)
        val error = mutableStateOf("")
        @Volatile private var cancelRequested = false

        fun cancelDownload() { cancelRequested = true }

        fun download(c: Context, m: LocalModel) {
            if (downloading.value != null) return
            val app = c.applicationContext
            downloading.value = m
            progress.value = 0f
            error.value = ""
            cancelRequested = false
            kotlin.concurrent.thread(isDaemon = true, name = "model-download") {
                try {
                    m.dir(app).mkdirs()
                    val parts = listOf(m.mmprojName to m.mmprojFile(app), m.modelName to m.modelFile(app))
                    val sizes = parts.map { (name, f) -> if (f.isFile) f.length() else headSize(m.url(name)) }
                    val total = sizes.sum().coerceAtLeast(1L)
                    var doneBefore = 0L
                    parts.forEachIndexed { i, (name, f) ->
                        if (!f.isFile) fetch(m.url(name), f) { got -> progress.value = (doneBefore + got).toFloat() / total }
                        doneBefore += sizes[i]
                        progress.value = doneBefore.toFloat() / total
                    }
                    select(m)
                } catch (t: Throwable) {
                    error.value = if (cancelRequested) "" else (t.message ?: t.javaClass.simpleName)
                } finally {
                    downloading.value = null
                }
            }
        }

        private fun open(url: String, method: String, from: Long = 0): HttpURLConnection {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = true
            conn.requestMethod = method
            conn.connectTimeout = 20_000
            conn.readTimeout = 60_000
            if (from > 0) conn.setRequestProperty("Range", "bytes=$from-")
            return conn
        }

        private fun headSize(url: String): Long {
            val conn = open(url, "HEAD")
            try {
                if (conn.responseCode !in 200..299) throw IOException("HTTP ${conn.responseCode}")
                return conn.contentLengthLong.coerceAtLeast(0L)
            } finally { conn.disconnect() }
        }

        /** Download [url] into [dest] via dest.part, resuming a partial file. */
        private fun fetch(url: String, dest: File, onBytes: (Long) -> Unit) {
            val part = File(dest.path + ".part")
            var have = if (part.isFile) part.length() else 0L
            val conn = open(url, "GET", have)
            try {
                val code = conn.responseCode
                if (code == 200 && have > 0) have = 0L // server ignored the range: start over
                else if (code != 200 && code != 206) throw IOException("HTTP $code")
                RandomAccessFile(part, "rw").use { raf ->
                    raf.setLength(have)
                    raf.seek(have)
                    conn.inputStream.use { input ->
                        val buf = ByteArray(1 shl 16)
                        var got = have
                        var lastReport = 0L
                        while (true) {
                            if (cancelRequested) throw IOException("cancelled")
                            val n = input.read(buf)
                            if (n < 0) break
                            raf.write(buf, 0, n)
                            got += n
                            if (got - lastReport > (1 shl 20)) { onBytes(got); lastReport = got }
                        }
                        onBytes(got)
                    }
                }
            } finally { conn.disconnect() }
            if (!part.renameTo(dest)) throw IOException("could not save ${dest.name}")
        }
    }
}
