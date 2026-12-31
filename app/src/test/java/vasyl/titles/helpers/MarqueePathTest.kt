package vasyl.titles.helpers

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarqueePathTest {

    /** 400 px in 10 s. */
    private val path = MarqueePath(startMs = 1_000, cycleMs = 10_000, distance = 400f)

    @Test
    fun theTextMovesEvenlyAndBeginsAgain() {
        assertEquals(0f, path.offsetAt(1_000), 0f)
        assertEquals(40f, path.offsetAt(2_000), 0.01f)
        assertEquals(396f, path.offsetAt(10_900), 0.01f)
        assertEquals(0f, path.offsetAt(11_000), 0f)
        assertEquals(0f, path.offsetAt(500), 0f) // before it began
    }

    @Test
    fun everyPlaceTheTextHadIsGiven() {
        val places = path.offsetsBetween(2_000, 2_150, gapPx = 1.5f, maxSteps = 24) // 6 px
        assertEquals(5, places.size)
        assertEquals(40f, places.first(), 0.01f)
        assertEquals(46f, places.last(), 0.01f)
    }

    @Test
    fun theEndOfACycleIsTheBeginningOfTheNext() {
        val places = path.offsetsBetween(10_950, 11_050, gapPx = 2f, maxSteps = 24)
        assertEquals(398f, places.first(), 0.05f)
        assertEquals(2f, places.last(), 0.05f)
        assertTrue(places.all { it in 0f..400f })
    }

    @Test
    fun aMomentIsOnePlace() {
        assertArrayEquals(floatArrayOf(40f), path.offsetsBetween(2_000, 2_000, 1.5f, 24), 0.01f)
        assertEquals(25, path.offsetsBetween(2_000, 6_000, 1.5f, 24).size)
    }
}
