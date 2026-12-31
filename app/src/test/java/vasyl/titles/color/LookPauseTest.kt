package vasyl.titles.color

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LookPauseTest {

    @Test
    fun aQuickLookComesSixTimesASecond() {
        assertEquals(6L, 1_000 / BackgroundColors.INTERVAL_MS)
        for (took in listOf(0L, 20L, 80L)) {
            assertEquals(BackgroundColors.INTERVAL_MS, took + BackgroundColors.pauseAfter(took, slow = false))
        }
    }

    @Test
    fun itRestsAtLeastAsLongAsItWorked() {
        assertEquals(120L, BackgroundColors.pauseAfter(120, slow = false))
        assertEquals(1_000L, BackgroundColors.pauseAfter(1_000, slow = true))
        assertTrue(BackgroundColors.pauseAfter(300, slow = true) + 300 >= BackgroundColors.SLOW_INTERVAL_MS)
    }
}
