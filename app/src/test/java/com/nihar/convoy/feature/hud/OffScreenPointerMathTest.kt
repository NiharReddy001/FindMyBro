package com.nihar.convoy.feature.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OffScreenPointerMathTest {
    @Test
    fun insideFrame_returnsNull() {
        val result = OffScreenPointerMath.clampToEdge(
            screenX = 500.0,
            screenY = 800.0,
            frameLeft = 48.0,
            frameTop = 200.0,
            frameRight = 1032.0,
            frameBottom = 1800.0,
        )
        assertNull(result)
    }

    @Test
    fun offScreenRight_clampsToRightEdgeAndPointsEast() {
        val result = OffScreenPointerMath.clampToEdge(
            screenX = 2000.0,
            screenY = 1000.0,
            frameLeft = 48.0,
            frameTop = 200.0,
            frameRight = 1032.0,
            frameBottom = 1800.0,
        )
        assertNotNull(result)
        assertEquals(1032f, result!!.xPx, 0.5f)
        assertEquals(1000f, result.yPx, 0.5f)
        assertEquals(90f, result.arrowAngleDeg, 0.5f)
    }

    @Test
    fun offScreenTop_clampsToTopEdgeAndPointsNorth() {
        val result = OffScreenPointerMath.clampToEdge(
            screenX = 540.0,
            screenY = -400.0,
            frameLeft = 48.0,
            frameTop = 200.0,
            frameRight = 1032.0,
            frameBottom = 1800.0,
        )
        assertNotNull(result)
        assertEquals(540f, result!!.xPx, 0.5f)
        assertEquals(200f, result.yPx, 0.5f)
        assertEquals(0f, result.arrowAngleDeg, 0.5f)
    }

    @Test
    fun offScreenBottomLeft_clampsWithinBounds() {
        val result = OffScreenPointerMath.clampToEdge(
            screenX = -1500.0,
            screenY = 2600.0,
            frameLeft = 48.0,
            frameTop = 200.0,
            frameRight = 1032.0,
            frameBottom = 1800.0,
        )
        assertNotNull(result)
        assertEquals(48f, result!!.xPx, 0.5f)
        assertEquals(1385.9f, result.yPx, 1f)
    }
}
