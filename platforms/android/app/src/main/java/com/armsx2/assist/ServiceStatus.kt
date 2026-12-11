// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.assist

import android.content.Context
import com.armsx2.runtime.MainActivityRuntime

/**
 * Nebula X2 distribution status, read from the project's data repository at app start.
 * status.json: { "enabled": true, "message": "" }. When "enabled" is false, games stop launching
 * and the message is shown. The last answer is kept, so it holds offline; a device that has
 * never reached the file plays normally.
 */
object ServiceStatus {
    // The GitHub API serves the file fresh; raw.githubusercontent.com keeps a copy for 5 minutes,
    // which held a switched-back-on app closed after the owner had already reopened it.
    private const val URL = "https://api.github.com/repos/0ome0/nebula-x2-data/contents/status.json"
    private const val FALLBACK_URL = "https://raw.githubusercontent.com/0ome0/nebula-x2-data/main/status.json"
    private const val PREF_OFF = "svc.off"
    private const val PREF_MSG = "svc.msg"

    fun refresh(context: Context) {
        kotlin.concurrent.thread(isDaemon = true, name = "svc-status") {
            for (u in listOf(URL, FALLBACK_URL)) if (runCatching {
                val c = java.net.URL(u).openConnection() as java.net.HttpURLConnection
                c.setRequestProperty("Accept", "application/vnd.github.raw+json")
                c.setRequestProperty("User-Agent", "NebulaX2")
                c.connectTimeout = 8_000
                c.readTimeout = 8_000
                c.useCaches = false
                val text = try {
                    if (c.responseCode == 200) c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() } else null
                } finally { c.disconnect() }
                val o = org.json.JSONObject(text ?: return@runCatching false)
                MainActivityRuntime.prefs.edit()
                    .putBoolean(PREF_OFF, !o.optBoolean("enabled", true))
                    .putString(PREF_MSG, o.optString("message"))
                    .apply()
                true
            }.getOrDefault(false)) break
        }
    }

    fun blocked(): Boolean = runCatching { MainActivityRuntime.prefs.getBoolean(PREF_OFF, false) }.getOrDefault(false)

    fun message(): String = runCatching { MainActivityRuntime.prefs.getString(PREF_MSG, null) }.getOrNull()
        ?.takeIf { it.isNotBlank() } ?: "Nebula X2 ปิดให้บริการแล้ว ขออภัยในความไม่สะดวก"

    /** For the launch path: true (and a notice) when games must not start. */
    fun blockLaunch(): Boolean {
        if (!blocked()) return false
        // Ask again now, so a switch turned back on lets the next tap through.
        MainActivityRuntime.instance?.let { refresh(it.applicationContext) }
        MainActivityRuntime.instance?.let { a ->
            a.runOnUiThread {
                android.app.AlertDialog.Builder(a)
                    .setTitle("Nebula X2")
                    .setMessage(message())
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
        }
        return true
    }
}
