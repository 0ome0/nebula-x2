// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.chd

import android.net.Uri
import com.armsx2.i18n.I18n
import com.armsx2.runtime.MainActivityRuntime
import java.io.File
import java.io.FileInputStream

/** Nebula X2: a CHD that is cut short gets a plain answer before the core's "decompression error". */
object ChdLaunchCheck {
    fun result(uri: String): ChdCheck.Result? {
        if (!uri.substringBefore('?').lowercase().endsWith(".chd") && !Uri.decode(uri).lowercase().endsWith(".chd")) return null
        val app = MainActivityRuntime.instance?.applicationContext ?: return null
        return runCatching {
            if (uri.startsWith("content://")) {
                app.contentResolver.openFileDescriptor(Uri.parse(uri), "r")!!.use { pfd ->
                    FileInputStream(pfd.fileDescriptor).channel.use { ChdCheck.quick(it) }
                }
            } else {
                val f = File(if (uri.startsWith("file://")) Uri.parse(uri).path ?: uri else uri)
                FileInputStream(f).channel.use { ChdCheck.quick(it) }
            }
        }.getOrNull()
    }

    fun message(r: ChdCheck.Result): String? = when (r) {
        is ChdCheck.Result.Incomplete -> I18n.get("chd.incomplete").format(r.have / 1048576.0, r.want / 1048576.0)
        ChdCheck.Result.BrokenMap -> I18n.get("chd.broken")
        is ChdCheck.Result.BadHunk -> I18n.get("chd.broken")
        else -> null
    }

    /** True (and a notice) when the game must not boot from this file. */
    fun blocks(uri: String): Boolean {
        val r = result(uri) ?: return false
        val msg = message(r) ?: return false
        val activity = MainActivityRuntime.instance ?: return true
        activity.runOnUiThread {
            android.app.AlertDialog.Builder(activity)
                .setTitle(I18n.get("chd.title"))
                .setMessage(msg)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
        return true
    }
}
