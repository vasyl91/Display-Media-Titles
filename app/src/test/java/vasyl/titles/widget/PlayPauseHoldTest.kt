package vasyl.titles.widget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayPauseHoldTest {

    private val hold = PlayPauseHold()

    @Test
    fun withoutAPressTheReportedStateIsShown() {
        assertTrue(hold.shows(playing = true, nowMs = 0))
        assertFalse(hold.shows(playing = false, nowMs = 0))
    }

    @Test
    fun aPressShowsTheOppositeWhileThePlayerReportsItsOldState() {
        assertTrue(hold.press(playing = true, nowMs = 1_000))
        assertFalse(hold.shows(playing = true, nowMs = 1_000))
        assertFalse(hold.shows(playing = true, nowMs = 2_999))
    }

    @Test
    fun aSecondPressIsNotTakenBeforeThePlayerAnswered() {
        assertTrue(hold.press(playing = false, nowMs = 1_000))
        assertFalse(hold.press(playing = false, nowMs = 1_400))
        assertTrue(hold.shows(playing = false, nowMs = 1_500))
    }

    @Test
    fun theAnswerEndsTheWait() {
        hold.press(playing = true, nowMs = 1_000)
        assertFalse(hold.shows(playing = false, nowMs = 1_300))
        // It plays again, by its own button: that is shown at once.
        assertTrue(hold.shows(playing = true, nowMs = 1_400))
        assertTrue(hold.press(playing = true, nowMs = 1_500))
    }

    @Test
    fun aPlayerThatDoesNotReactGetsItsRealSymbolBack() {
        hold.press(playing = false, nowMs = 1_000)
        assertFalse(hold.shows(playing = false, nowMs = 1_000 + PlayPauseHold.HOLD_MS))
        assertTrue(hold.press(playing = false, nowMs = 3_100))
    }
}
