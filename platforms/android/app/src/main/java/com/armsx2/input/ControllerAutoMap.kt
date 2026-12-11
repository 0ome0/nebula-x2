// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.input

import android.content.Context
import android.view.InputDevice
import android.view.KeyEvent
import androidx.core.content.edit
import com.armsx2.i18n.I18n
import com.armsx2.runtime.MainActivityRuntime

/**
 * MatePad fork: automatic button mapping for a newly connected controller.
 *
 * The stock bindings assume a standard Android gamepad (one that reports KEYCODE_BUTTON_A/B/X/Y).
 * Many cheap Bluetooth pads and PS2-to-USB adapters are plain HID joysticks instead: Android gives
 * them KEYCODE_BUTTON_1..16, so with the stock bindings none of their face buttons do anything until
 * the user remaps every button by hand.
 *
 * When a controller connects, this picks a profile from what the device reports and applies it to
 * Player 1's GLOBAL bindings, but only while those bindings are still untouched (equal to the stock
 * defaults or to the profile this class applied last). A mapping the user edited is never
 * overwritten. Connecting a standard pad after a generic one puts the stock defaults back, so in
 * practice each kind of controller gets the right layout.
 */
object ControllerAutoMap {
    private const val KEY_ENABLED = "pad.automap.enabled"
    private const val KEY_APPLIED = "pad.automap.applied"

    /** A profile maps PS2 action ids to the physical keycode that should drive them. */
    enum class Profile(val id: String, val buttons: Map<String, Int>) {
        /** Standard Android gamepad: the stock defaults. */
        STANDARD("standard", emptyMap()),

        /** Generic DirectInput-style HID pad (Logitech D-mode, most PC/Bluetooth "gamepad" modes). */
        GENERIC_HID(
            "generic_hid",
            mapOf(
                "square" to KeyEvent.KEYCODE_BUTTON_1,
                "cross" to KeyEvent.KEYCODE_BUTTON_2,
                "circle" to KeyEvent.KEYCODE_BUTTON_3,
                "triangle" to KeyEvent.KEYCODE_BUTTON_4,
                "l1" to KeyEvent.KEYCODE_BUTTON_5,
                "r1" to KeyEvent.KEYCODE_BUTTON_6,
                "l2" to KeyEvent.KEYCODE_BUTTON_7,
                "r2" to KeyEvent.KEYCODE_BUTTON_8,
                "select" to KeyEvent.KEYCODE_BUTTON_9,
                "start" to KeyEvent.KEYCODE_BUTTON_10,
                "l3" to KeyEvent.KEYCODE_BUTTON_11,
                "r3" to KeyEvent.KEYCODE_BUTTON_12,
            ),
        ),

        /** PS2-to-USB adapters ("Twin USB Joystick" and clones): PS2 button order. */
        PS2_ADAPTER(
            "ps2_adapter",
            mapOf(
                "triangle" to KeyEvent.KEYCODE_BUTTON_1,
                "circle" to KeyEvent.KEYCODE_BUTTON_2,
                "cross" to KeyEvent.KEYCODE_BUTTON_3,
                "square" to KeyEvent.KEYCODE_BUTTON_4,
                "l2" to KeyEvent.KEYCODE_BUTTON_5,
                "r2" to KeyEvent.KEYCODE_BUTTON_6,
                "l1" to KeyEvent.KEYCODE_BUTTON_7,
                "r1" to KeyEvent.KEYCODE_BUTTON_8,
                "select" to KeyEvent.KEYCODE_BUTTON_9,
                "start" to KeyEvent.KEYCODE_BUTTON_10,
                "l3" to KeyEvent.KEYCODE_BUTTON_11,
                "r3" to KeyEvent.KEYCODE_BUTTON_12,
            ),
        );

        /** The keycode this profile wants for [action] (stock default when it doesn't say). */
        fun keyFor(action: ControllerMappings.Action): Int =
            buttons[action.id] ?: action.defaultPhysicalKeyCode

        companion object {
            fun byId(id: String?): Profile? = values().firstOrNull { it.id == id }
        }
    }

    /** Known PS2-to-USB adapters, by (vendorId, productId). */
    private val PS2_ADAPTERS = setOf(
        0x0810 to 0x0001, // "Twin USB Joystick" / Personal Communication Systems
        0x0810 to 0x0003,
        0x0E8F to 0x0003, // GreenAsia PS2 adapter
        0x0925 to 0x8866, // WiseGroup "MP-8866 Dual USB Joypad"
    )

    /** The actions a profile manages: the face/shoulder/system buttons. D-pad and stick
     *  directions are left alone, they already arrive as standard keycodes/axes on every pad. */
    private val managed: List<ControllerMappings.Action>
        get() = ControllerMappings.actions.filter { it.id in Profile.GENERIC_HID.buttons.keys }

    fun isEnabled(): Boolean = MainActivityRuntime.prefs.getBoolean(KEY_ENABLED, true)
    fun setEnabled(on: Boolean) = MainActivityRuntime.prefs.edit { putBoolean(KEY_ENABLED, on) }

    private fun isGamepad(dev: InputDevice): Boolean {
        if (dev.isVirtual) return false
        val s = dev.sources
        return (s and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (s and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
    }

    /** Pick the profile for [dev], or null when it can't tell (leave the bindings alone). */
    fun detect(dev: InputDevice): Profile? {
        if (!isGamepad(dev)) return null
        if ((dev.vendorId to dev.productId) in PS2_ADAPTERS) return Profile.PS2_ADAPTER
        val std = dev.hasKeys(
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B,
            KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y,
        )
        if (std.all { it }) return Profile.STANDARD
        val numbered = dev.hasKeys(
            KeyEvent.KEYCODE_BUTTON_1, KeyEvent.KEYCODE_BUTTON_2,
            KeyEvent.KEYCODE_BUTTON_3, KeyEvent.KEYCODE_BUTTON_4,
        )
        if (numbered.all { it }) return Profile.GENERIC_HID
        return null
    }

    /** True while Player 1's global bindings are exactly what [profile] would set. */
    private fun bindingsMatch(profile: Profile): Boolean =
        managed.all { ControllerMappings.physicalForScope(it, ControllerMappings.P1, null) == profile.keyFor(it) }

    private fun apply(profile: Profile) {
        if (profile == Profile.STANDARD) {
            ControllerMappings.reset(ControllerMappings.P1, null)
        } else {
            managed.forEach { ControllerMappings.bind(it, profile.keyFor(it), ControllerMappings.P1, null) }
        }
        MainActivityRuntime.prefs.edit { putString(KEY_APPLIED, profile.id) }
    }

    /**
     * Called when a controller connects. Returns the profile it switched to, or null when nothing
     * changed (disabled, unknown device, user-edited bindings, or already on that profile).
     */
    fun onDeviceAdded(context: Context, deviceId: Int): Profile? {
        if (!isEnabled()) return null
        val dev = InputDevice.getDevice(deviceId) ?: return null
        val target = detect(dev) ?: return null
        val last = Profile.byId(MainActivityRuntime.prefs.getString(KEY_APPLIED, null)) ?: Profile.STANDARD
        if (!bindingsMatch(last)) return null // the user edited the mapping: hands off
        if (target == last) return null
        apply(target)
        if (target != Profile.STANDARD) {
            val msg = I18n.get("pad.automap.applied").replace("{name}", dev.name ?: "")
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
        }
        return target
    }

    /** Force the detected profile onto Player 1 for [deviceId], even over edited bindings
     *  (the "Auto-map now" button). Returns the profile, or null if the device is unknown. */
    fun applyNow(deviceId: Int): Profile? {
        val dev = InputDevice.getDevice(deviceId) ?: return null
        val target = detect(dev) ?: return null
        apply(target)
        return target
    }
}
