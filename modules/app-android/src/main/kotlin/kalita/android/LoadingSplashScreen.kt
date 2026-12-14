// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

private const val SPLASH_BG_ARGB = 0xFF1B1F2AL
private const val OUTER_COLOR_ARGB = 0xFFF2C94CL
private const val MIDDLE_COLOR_ARGB = 0xFFD4A017L
private const val INNER_COLOR_ARGB = 0xFFFFE9A8L

private const val CANVAS_SIZE_DP = 108
private const val VIEWPORT_UNITS = 108f

private const val OUTER_RADIUS_UNITS = 40f
private const val MIDDLE_RADIUS_UNITS = 30f
private const val INNER_RADIUS_UNITS = 20f

private const val OUTER_STROKE_UNITS = 5f
private const val MIDDLE_STROKE_UNITS = 5f
private const val INNER_STROKE_UNITS = 6f

private const val FULL_CIRCLE_DEGREES = 360f
private const val RING_BASE_START_DEGREES = 180f
private const val OUTER_SWEEP_DEGREES = 280.8f
private const val MIDDLE_SWEEP_DEGREES = 234f
private const val INNER_SWEEP_DEGREES = 198f

private const val OUTER_DURATION_MS = 1400
private const val MIDDLE_DURATION_MS = 1100
private const val INNER_DURATION_MS = 850

/**
 * Full-screen loading view matching the system splash screen (`#1B1F2A` and the three rotating
 * gold rings from `splash_rings_static.xml`), looping continuously while a database opens.
 */
@Composable
internal fun LoadingSplashScreen() {
    val transition = rememberInfiniteTransition(label = "splash-rings")
    val outerAngle = rememberRingRotation(transition, OUTER_DURATION_MS, FULL_CIRCLE_DEGREES, "outer")
    val middleAngle = rememberRingRotation(transition, MIDDLE_DURATION_MS, -FULL_CIRCLE_DEGREES, "middle")
    val innerAngle = rememberRingRotation(transition, INNER_DURATION_MS, FULL_CIRCLE_DEGREES, "inner")

    Box(
        modifier = Modifier.fillMaxSize().background(Color(SPLASH_BG_ARGB)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(CANVAS_SIZE_DP.dp)) {
            val scale = size.minDimension / VIEWPORT_UNITS
            drawSplashRing(
                radiusPx = OUTER_RADIUS_UNITS * scale,
                strokeWidthPx = OUTER_STROKE_UNITS * scale,
                color = Color(OUTER_COLOR_ARGB),
                startAngle = RING_BASE_START_DEGREES + outerAngle.value,
                sweepAngle = OUTER_SWEEP_DEGREES,
            )
            drawSplashRing(
                radiusPx = MIDDLE_RADIUS_UNITS * scale,
                strokeWidthPx = MIDDLE_STROKE_UNITS * scale,
                color = Color(MIDDLE_COLOR_ARGB),
                startAngle = RING_BASE_START_DEGREES + middleAngle.value,
                sweepAngle = MIDDLE_SWEEP_DEGREES,
            )
            drawSplashRing(
                radiusPx = INNER_RADIUS_UNITS * scale,
                strokeWidthPx = INNER_STROKE_UNITS * scale,
                color = Color(INNER_COLOR_ARGB),
                startAngle = RING_BASE_START_DEGREES + innerAngle.value,
                sweepAngle = INNER_SWEEP_DEGREES,
            )
        }
    }
}

@Composable
private fun rememberRingRotation(
    transition: androidx.compose.animation.core.InfiniteTransition,
    durationMs: Int,
    targetDegrees: Float,
    label: String,
): State<Float> =
    transition.animateFloat(
        initialValue = 0f,
        targetValue = targetDegrees,
        animationSpec =
            infiniteRepeatable(
                animation = tween(durationMillis = durationMs, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
        label = label,
    )

private fun DrawScope.drawSplashRing(
    radiusPx: Float,
    strokeWidthPx: Float,
    color: Color,
    startAngle: Float,
    sweepAngle: Float,
) {
    val diameter = radiusPx * 2f
    drawArc(
        color = color,
        startAngle = startAngle,
        sweepAngle = sweepAngle,
        useCenter = false,
        topLeft = Offset(center.x - radiusPx, center.y - radiusPx),
        size = Size(diameter, diameter),
        style = Stroke(width = strokeWidthPx, cap = StrokeCap.Round),
    )
}
