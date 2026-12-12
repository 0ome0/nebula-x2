// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.chd

import com.armsx2.i18n.I18n
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import java.io.FileOutputStream

/**
 * MatePad fork: runs an ISO → CHD conversion ([ChdWriter]) on a background thread, with state the
 * settings UI observes. One conversion at a time.
 */
object ChdConverter {
    enum class State { IDLE, RUNNING, DONE, FAILED, CANCELLED }

    val state = mutableStateOf(State.IDLE)
    val progress = mutableFloatStateOf(0f)
    val message = mutableStateOf("")
    /** The source ISO of the last successful conversion, offered for deletion. */
    val lastSource = mutableStateOf<Uri?>(null)

    @Volatile private var cancel = false

    fun displayName(context: Context, uri: Uri): String =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment.orEmpty()

    private fun size(context: Context, uri: Uri): Long =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
            }
        }.getOrNull() ?: -1L

    fun start(context: Context, source: Uri, target: Uri) {
        if (state.value == State.RUNNING) return
        val app = context.applicationContext
        cancel = false
        progress.floatValue = 0f
        message.value = ""
        lastSource.value = null
        state.value = State.RUNNING
        kotlin.concurrent.thread(name = "chd-convert") {
            val resolver = app.contentResolver
            try {
                val length = size(app, source)
                require(length > 0) { "unknown file size" }
                val result = resolver.openFileDescriptor(target, "rw")!!.use { pfd ->
                    FileOutputStream(pfd.fileDescriptor).channel.use { ch ->
                        resolver.openInputStream(source)!!.buffered(1 shl 20).use { input ->
                            ChdWriter().write(input, length, ch) { done, total ->
                                progress.floatValue = done.toFloat() / total
                                !cancel
                            }
                        }
                    }
                }
                // Read the new file back the way the emulator will, before calling it done.
                message.value = I18n.get("chd.verifying")
                progress.floatValue = 0f
                val check = resolver.openFileDescriptor(target, "r")!!.use { pfd ->
                    java.io.FileInputStream(pfd.fileDescriptor).channel.use { ch ->
                        ChdCheck.full(ch) { f -> progress.floatValue = f; !cancel }
                    }
                }
                if (cancel) throw InterruptedException("cancelled")
                if (check != ChdCheck.Result.Ok) error(I18n.get("chd.verifyFailed") + " (" + check + ")")
                val pct = 100.0 * result.outputBytes / result.inputBytes
                message.value = "%.0f MB → %.0f MB (%.0f%%)".format(
                    result.inputBytes / 1048576.0, result.outputBytes / 1048576.0, pct,
                )
                lastSource.value = source
                state.value = State.DONE
            } catch (t: Throwable) {
                runCatching { DocumentsContract.deleteDocument(resolver, target) }
                if (cancel) {
                    state.value = State.CANCELLED
                } else {
                    message.value = t.message ?: t.javaClass.simpleName
                    state.value = State.FAILED
                }
            }
        }
    }

    fun cancel() {
        cancel = true
    }

    /** Delete the converted ISO (only on the player's say-so, from the UI). */
    fun deleteSource(context: Context): Boolean {
        val uri = lastSource.value ?: return false
        val ok = runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }.getOrDefault(false)
        if (ok) lastSource.value = null
        return ok
    }
}
