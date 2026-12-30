package com.nihar.convoy.feature.hud

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.min

/**
 * Pure Kotlin viewport clamping math for off-screen teammate edge pointers.
 *
 * Returns `null` when a rider falls inside the unobstructed map frame, otherwise projects
 * a ray from the frame center toward the rider and clamps it onto the inset edge box.
 */
object OffScreenPointerMath {
    data class ClampedPointer(
        val xPx: Float,
        val yPx: Float,
        val arrowAngleDeg: Float,
    )

    fun clampToEdge(
        screenX: Double,
        screenY: Double,
        frameLeft: Double,
        frameTop: Double,
        frameRight: Double,
        frameBottom: Double,
    ): ClampedPointer? {
        if (!screenX.isFinite() || !screenY.isFinite()) return null
        if (frameRight <= frameLeft || frameBottom <= frameTop) return null

        val isInside = screenX in frameLeft..frameRight && screenY in frameTop..frameBottom
        if (isInside) return null

        val centerX = (frameLeft + frameRight) * 0.5
        val centerY = (frameTop + frameBottom) * 0.5
        val halfW = (frameRight - frameLeft) * 0.5
        val halfH = (frameBottom - frameTop) * 0.5

        val dx = screenX - centerX
        val dy = screenY - centerY
        if (dx == 0.0 && dy == 0.0) return null

        val scaleX = if (abs(dx) > 1e-6) halfW / abs(dx) else Double.POSITIVE_INFINITY
        val scaleY = if (abs(dy) > 1e-6) halfH / abs(dy) else Double.POSITIVE_INFINITY
        val scale = min(scaleX, scaleY)

        val clampedX = (centerX + dx * scale).coerceIn(frameLeft, frameRight)
        val clampedY = (centerY + dy * scale).coerceIn(frameTop, frameBottom)

        // Up-pointing arrow base vector is (0, -1), so 0 deg = straight up, 90 deg = right.
        val angleRad = atan2(dy, dx)
        val arrowDeg = Math.toDegrees(angleRad) + 90.0
        val normalizedDeg = ((arrowDeg % 360.0) + 360.0) % 360.0

        return ClampedPointer(
            xPx = clampedX.toFloat(),
            yPx = clampedY.toFloat(),
            arrowAngleDeg = normalizedDeg.toFloat(),
        )
    }
}
