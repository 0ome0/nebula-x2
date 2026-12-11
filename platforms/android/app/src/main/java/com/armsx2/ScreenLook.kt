// SPDX-License-Identifier: GPL-3.0+
package com.armsx2

import android.content.Context
import java.io.File

/**
 * MatePad fork: one-tap "screen look" (picture enhancement), offered in the in-game menu.
 *
 *  - NORMAL: no post-processing.
 *  - SHARP: FSR1 spatial upscaling with RCAS sharpening to the tablet's screen (the core's
 *    Upscaler = 2). Crisper edges at no change to the internal resolution.
 *  - CRT: an old-TV look (scanlines, mask, curvature) from the bundled crt-matepad shader, run
 *    through the RetroArch shader chain.
 *
 * The CRT shader ships in the APK (assets/matepad_shaders, our own GPL shader) and is copied into
 * the shaders folder on start, so it works offline and shows up in the normal shader picker too.
 */
object ScreenLook {
    const val NORMAL = 0
    const val SHARP = 1
    const val CRT = 2

    private const val ASSET_DIR = "matepad_shaders"
    private const val PACK_DIR = "MatePad"
    private const val CRT_PRESET = "crt-matepad.slangp"

    /** FSR1 in the core's GSUpscaler enum. */
    const val UPSCALER_FSR1 = 2

    fun crtPresetPath(context: Context): String =
        File(File(ShaderRepo.shadersRoot(context), PACK_DIR), CRT_PRESET).absolutePath

    /** Copy the bundled shaders into the shaders folder (only what's missing or changed). */
    fun install(context: Context) {
        runCatching {
            val dest = File(ShaderRepo.shadersRoot(context), PACK_DIR).apply { mkdirs() }
            val names = context.assets.list(ASSET_DIR) ?: return
            for (name in names) {
                val bytes = context.assets.open("$ASSET_DIR/$name").use { it.readBytes() }
                val f = File(dest, name)
                if (!f.exists() || f.length() != bytes.size.toLong()) f.writeBytes(bytes)
            }
        }
    }

    /** Which look the current settings amount to, or -1 when they are something else. */
    fun current(context: Context, upscaler: Int, chainOn: Boolean, chainPreset: String): Int = when {
        chainOn && chainPreset == crtPresetPath(context) -> CRT
        !chainOn && upscaler == UPSCALER_FSR1 -> SHARP
        !chainOn && upscaler == 0 -> NORMAL
        else -> -1
    }
}
