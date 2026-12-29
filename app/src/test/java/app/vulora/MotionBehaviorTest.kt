package app.vulora

import org.junit.Assert.assertEquals
import org.junit.Test

class MotionBehaviorTest {
    @Test fun revealCoversTheFarthestCorner() {
        assertEquals(500f, themeRevealRadius(300f, 400f, 0f, 0f), 0.01f)
        assertEquals(250f, themeRevealRadius(300f, 400f, 150f, 200f), 0.01f)
        assertEquals(500f, themeRevealRadius(300f, 400f, 300f, 400f), 0.01f)
    }

    @Test fun dragUsesDistanceOrIntentionalSameDirectionFling() {
        fun step(dx: Float, velocity: Float = 0f, prev: Boolean = true, next: Boolean = true) =
            spendingSwipeStep(dx, 1000f, velocity, 1000f, prev, next)
        assertEquals(0, step(200f))
        assertEquals(1, step(250f))
        assertEquals(-1, step(-250f))
        assertEquals(1, step(100f, 1600f))
        assertEquals(-1, step(-100f, -1600f))
        assertEquals(0, step(100f, -1600f))
        assertEquals(0, step(25f, 1600f))
        assertEquals(0, step(-400f, next = false))
        assertEquals(0, step(400f, prev = false))
    }
    @org.junit.Test fun homeFoxCurlTracksScrollPositionInBothDirections() {
        val offsets = listOf(0, 56, 112, 56, 0, -8, 180)
        org.junit.Assert.assertEquals(listOf(0f, .5f, 1f, .5f, 0f, 0f, 1f),
            offsets.map { foxCurlFraction(0, it, 112f) })
        org.junit.Assert.assertEquals(1f, foxCurlFraction(1, 0, 112f), 0f)
    }

    @Test fun foxRunStaysInsideSlotEvenDuringInterruptedTransitions() {
        for (i in -10..110) {
            val x = foxRunOffset(i / 100f, 88f)
            org.junit.Assert.assertTrue(x in -88f..0f)
        }
        assertEquals(0f, foxRunOffset(1f, 88f), 0f)
        assertEquals(0f, foxRunOffset(0f, -2f), 0f)
    }
}
