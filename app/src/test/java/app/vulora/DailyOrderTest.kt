package app.vulora

import org.junit.Assert.assertEquals
import org.junit.Test

class DailyOrderTest {
    @Test fun netHasPriorityWithoutChangingPreferences() {
        val ordered = listOf(DisplayOption.GROSS, DisplayOption.SPENT, DisplayOption.RECEIVED)
        for (mask in 0..7) {
            val enabled = ordered.filterIndexed { index, _ -> (mask and (1 shl index)) != 0 }
            assertEquals(enabled, dailyOrder(enabled.reversed().toSet() + DisplayOption.DATES))
        }
    }

    @Test fun unrelatedPreferencesNeverShowAmounts() {
        assertEquals(emptyList<DisplayOption>(), dailyOrder(setOf(DisplayOption.BATCH, DisplayOption.TAIL)))
    }
}
