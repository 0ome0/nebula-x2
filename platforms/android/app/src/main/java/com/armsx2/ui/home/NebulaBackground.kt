// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.ui.home

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * MatePad fork (Nebula X2): the default library backdrop. A deep-space gradient with two slow,
 * drifting nebula glows in the icon's violet and cyan, and a field of softly twinkling stars.
 * Plain Compose Canvas, no GL: one cheap redraw per frame, and nothing for a weak GPU to fail on.
 */
@Composable
fun NebulaBackground(modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "nebula")
    val phase by t.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(60_000, easing = LinearEasing), RepeatMode.Restart),
        label = "phase",
    )
    // Fixed star field (deterministic, so it does not jump between recompositions).
    val stars = remember {
        val r = java.util.Random(0x5EB01A)
        List(140) { Triple(r.nextFloat(), r.nextFloat(), r.nextFloat()) }
    }
    val shooters = remember { listOf(Triple(0.10f, 0.08f, 0.0f), Triple(0.45f, 0.02f, 0.37f), Triple(0.25f, 0.40f, 0.71f)) }
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawRect(Brush.verticalGradient(listOf(Color(0xFF0A0820), Color(0xFF130C33), Color(0xFF070514))))
        val a = phase * 2f * PI.toFloat()
        val violet = Offset(w * (0.28f + 0.08f * cos(a)), h * (0.30f + 0.06f * sin(a)))
        val cyan = Offset(w * (0.78f + 0.06f * sin(a * 2)), h * (0.72f + 0.07f * cos(a)))
        val pink = Offset(w * (0.62f + 0.05f * cos(a * 3)), h * (0.18f + 0.04f * sin(a * 2)))
        drawCircle(Brush.radialGradient(listOf(Color(0x667B4DFF), Color.Transparent), violet, w * 0.55f), w * 0.55f, violet)
        drawCircle(Brush.radialGradient(listOf(Color(0x4D27C8E8), Color.Transparent), cyan, w * 0.45f), w * 0.45f, cyan)
        drawCircle(Brush.radialGradient(listOf(Color(0x33FF5AC8), Color.Transparent), pink, w * 0.30f), w * 0.30f, pink)
        // Slowly turning spiral of dust around the violet core.
        val spin = a * 0.5f
        for (k in 0 until 70) {
            val f = k / 70f
            val ang = spin + f * 9f
            val rad = w * (0.04f + 0.30f * f)
            val p = Offset(violet.x + cos(ang) * rad, violet.y + sin(ang) * rad * 0.55f)
            drawCircle(Color(0xFFC9B8FF).copy(alpha = 0.22f * (1f - f)), radius = 1.2f + 2.4f * (1f - f), center = p)
        }
        // Shooting stars: three staggered streaks, each visible for a short slice of its cycle.
        shooters.forEach { (sx, sy, off) ->
            val cyc = ((phase * 12f) + off) % 1f
            if (cyc < 0.12f) {
                val k = cyc / 0.12f
                val head = Offset(w * (sx + 0.35f * k), h * (sy + 0.22f * k))
                val tail = Offset(head.x - w * 0.09f, head.y - h * 0.056f)
                drawLine(
                    Brush.linearGradient(listOf(Color.Transparent, Color(0xFFB9F6FF).copy(alpha = 0.9f * (1f - k))), tail, head),
                    tail, head, strokeWidth = 2.2f,
                )
                drawCircle(Color.White.copy(alpha = 1f - k), radius = 2.4f, center = head)
            }
        }
        stars.forEach { (x, y, s) ->
            val twinkle = 0.35f + 0.65f * (0.5f + 0.5f * sin(a * 8f + s * 40f))
            drawCircle(Color.White.copy(alpha = (0.25f + 0.6f * s) * twinkle), radius = 0.6f + s * 1.8f, center = Offset(x * w, y * h))
        }
    }
}
