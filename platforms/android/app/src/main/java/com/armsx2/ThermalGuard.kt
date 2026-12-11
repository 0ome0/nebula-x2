// SPDX-License-Identifier: GPL-3.0+
package com.armsx2

import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.core.content.edit
import com.armsx2.i18n.I18n
import com.armsx2.runtime.MainActivityRuntime
import com.armsx2.ui.WelcomeBanner
import kr.co.iefriends.pcsx2.NativeApp

/**
 * MatePad fork: "cool mode". Kirin tablets heat up under sustained load and then throttle hard,
 * which shows up as sudden slowdowns. When the device reports it is getting hot, this drops the
 * internal resolution of the running game to native (the biggest GPU load the player controls),
 * and puts the player's resolution back once it has cooled.
 *
 * Two signals, whichever arrives:
 *  - PowerManager's thermal status (Android 10+), hot at MODERATE, cool again at LIGHT or below;
 *  - the battery temperature from [BatteryWatcher] (every device), hot at [HOT_TENTHS], cool at
 *    [COOL_TENTHS]. Some vendor builds never report a thermal status, so this is the fallback.
 *
 * The change is live only (never written to settings): the player's saved resolution is untouched,
 * and a new game session starts from it.
 */
object ThermalGuard {
    private const val PREF = "thermal.coolMode"
    private const val HOT_TENTHS = 420 // 42.0 C
    private const val COOL_TENTHS = 380 // 38.0 C

    /** The switch (App settings). Default on. */
    val enabled = androidx.compose.runtime.mutableStateOf(true)

    /** Resolution to restore when cool, or null while cool mode is not holding it down. */
    private var savedUpscale: Float? = null
    private var thermalHot = false
    private var batteryHot = false
    private var listener: Any? = null

    fun load() {
        enabled.value = runCatching { MainActivityRuntime.prefs.getBoolean(PREF, true) }.getOrDefault(true)
    }

    fun set(context: Context, value: Boolean) {
        enabled.value = value
        MainActivityRuntime.prefs.edit { putBoolean(PREF, value) }
        if (!value) restore(context)
    }

    fun start(context: Context) {
        if (listener != null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val pm = context.getSystemService(PowerManager::class.java) ?: return
        val app = context.applicationContext
        val l = PowerManager.OnThermalStatusChangedListener { status ->
            thermalHot = when {
                status >= PowerManager.THERMAL_STATUS_MODERATE -> true
                status <= PowerManager.THERMAL_STATUS_LIGHT -> false
                else -> thermalHot
            }
            evaluate(app)
        }
        runCatching { pm.addThermalStatusListener(app.mainExecutor, l) }.onSuccess { listener = l }
    }

    /** Fed by [BatteryWatcher] on every battery broadcast. */
    fun onBatteryTemperature(context: Context, tenths: Int) {
        if (tenths == Int.MIN_VALUE) return
        batteryHot = when {
            tenths >= HOT_TENTHS -> true
            tenths <= COOL_TENTHS -> false
            else -> batteryHot
        }
        evaluate(context.applicationContext)
    }

    /** A new game session starts from the player's own resolution. */
    fun resetForNewSession() {
        savedUpscale = null
    }

    private fun evaluate(context: Context) {
        if (!enabled.value) return
        if (thermalHot || batteryHot) coolDown(context) else restore(context)
    }

    private fun running() = MainActivityRuntime.eState.value == EmuState.RUNNING

    private fun coolDown(context: Context) {
        if (savedUpscale != null || !running()) return
        val current = MainActivityRuntime.upscale.value
        if (current <= 1f) return
        savedUpscale = current
        applyUpscale(1f)
        WelcomeBanner.show(I18n.get("thermal.coolMode.on"))
    }

    private fun restore(context: Context) {
        val back = savedUpscale ?: return
        savedUpscale = null
        if (!running()) return
        applyUpscale(back)
        WelcomeBanner.show(I18n.get("thermal.coolMode.off"))
    }

    private fun applyUpscale(value: Float) {
        MainActivityRuntime.upscale.value = value
        runCatching { NativeApp.renderUpscalemultiplier(value) }
    }
}
