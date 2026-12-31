package vasyl.titles.fyt

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BtCoverTimesTest {

    private val times = BtCoverTimes()

    /** The wall clock is this much ahead of the elapsed one. */
    private val wall = 1_000_000L

    @Test
    fun aNewTitleIsANewSongAndTheSameOneIsNot() {
        assertTrue(times.onTitle("One", 1_000))
        assertFalse(times.onTitle("One", 2_000))
        assertFalse(times.onTitle("", 3_000))
        assertFalse(times.onTitle("unknown", 3_000))
        assertFalse(times.onTitle("One", 4_000))
        assertTrue(times.onTitle("Two", 5_000))
    }

    @Test
    fun theFirstSongTakesAFileOfAnyAge() {
        times.onTitle("One", 100_000)
        assertTrue(times.isFresh(wall + 5, wall + 101_000, 101_000))
        assertFalse(times.isFresh(0, wall + 101_000, 101_000)) // no file
    }

    @Test
    fun theFileOfTheSongBeforeIsNotTaken() {
        times.onTitle("One", 1_000)
        times.onTitle("Two", 100_000)
        assertFalse(times.isFresh(wall + 50_000, wall + 101_500, 101_500))
        assertTrue(times.isFresh(wall + 100_800, wall + 101_500, 101_500))
        assertTrue(times.isFresh(wall + 99_000, wall + 101_500, 101_500)) // written just before the title came
    }

    @Test
    fun aClockThatWasSetMeanwhileDoesNotMatter() {
        times.onTitle("One", 1_000)
        times.onTitle("Two", 100_000)
        val set = 1_700_000_000_000L
        assertTrue(times.isFresh(set + 1_000, set + 1_500, 101_500))
        assertFalse(times.isFresh(wall + 100_800, set + 1_500, 101_500)) // of before the clock was set
    }
}
