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
}
