// SPDX-License-Identifier: GPL-3.0+
package com.armsx2

import android.content.Context
import com.armsx2.config.ConfigStore
import com.armsx2.i18n.I18n
import com.armsx2.ui.WelcomeBanner

/**
 * MatePad fork: if a game boot on Vulkan kills the app before the renderer opens, the next launch
 * switches the global renderer to OpenGL and says so. Some tablet GPUs (Huawei Maleoon on the
 * MatePad 11.5 S) advertise Vulkan 1.1 but crash in the driver while the GS device is created, so
 * the stock "Vulkan by default" leaves the player with an app that closes on every game.
 *
 * A pending flag is written (synchronously) as the game starts, cleared once the VM reports
 * running or the player is back in the library. A flag still set at the next launch means that
 * boot never finished. Only Vulkan boots are acted on, once per install, so a crash on OpenGL (or
 * a later deliberate return to Vulkan) is left alone.
 */
object RendererFallback {
    private const val PREFS = "matepad_renderer_fallback"
    private const val KEY_PENDING = "pending"
    private const val KEY_DONE = "switchedOnce"

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun onGameStarting(context: Context, renderer: String) {
        runCatching { prefs(context).edit().putString(KEY_PENDING, renderer).commit() }
    }

    fun onBootFinished(context: Context) {
        runCatching { prefs(context).edit().remove(KEY_PENDING).apply() }
    }

    /** Call at launch, before the renderer state is read from the global settings. */
    fun checkAtLaunch(context: Context) {
        runCatching {
            val p = prefs(context)
            val pending = p.getString(KEY_PENDING, null) ?: return
            p.edit().remove(KEY_PENDING).commit()
            if (pending != "vulkan" || p.getBoolean(KEY_DONE, false)) return
            val g = ConfigStore.loadGlobal()
            if (g.output.renderer != "vulkan") return
            ConfigStore.saveGlobal(g.copy(output = g.output.copy(renderer = "opengl")))
            p.edit().putBoolean(KEY_DONE, true).commit()
            WelcomeBanner.show(I18n.get("rendererFallback.switched"))
        }
    }
}
