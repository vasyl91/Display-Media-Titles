package vasyl.titles.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vasyl.titles.overlay.CaptionDrag.Grab

class CaptionPlacementTest {

    private val box = CaptionBox(200, 100, 400, 40)
    private fun drag() = CaptionDrag(1024, 600, 1f, 48)

    @Test
    fun withoutAPlaceTheCaptionLiesOnTheStatusBarAsBefore() {
        val stored = CaptionPosition(margin = 130, width = 460, top = null, offset = -3)
        assertFalse(stored.isFree)
        assertEquals(CaptionBox(130, -3, 460, 24), stored.box(24, 1024, 600))
        // Nothing is checked against the screen, as before.
        assertEquals(CaptionBox(900, 0, 460, 24), CaptionPosition(900, 460, null, 0).box(24, 1024, 600))
    }

    @Test
    fun aPlaceIsWhereTheEditorShowedIt() {
        val stored = CaptionPosition(130, 460, null, offset = 7).placedAt(box)
        assertTrue(stored.isFree)
        assertEquals(box, stored.box(40, 1024, 600))
        // The buttons go on from there.
        assertEquals(box.moved(0, 1), stored.copy(offset = 8).box(40, 1024, 600))
    }

    @Test
    fun aPlaceOfAnotherResolutionStaysOnTheScreen() {
        val stored = CaptionPosition(1500, 800, 1100, 0)
        assertEquals(CaptionBox(224, 560, 800, 40), stored.box(40, 1024, 600))
        assertEquals(CaptionBox(0, 0, 600, 40), CaptionPosition(-5, 800, -5, 0).box(40, 600, 1024))
    }

    @Test
    fun theMiddleMovesTheCaptionWithoutAJump() {
        val drag = drag()
        assertTrue(drag.begin(box, 390f, 111f))
        assertEquals(Grab.WHOLE, drag.grab)
        assertEquals(box, drag.moveTo(box, 390f, 111f))
        assertEquals(box.moved(100, 300), drag.moveTo(box, 490f, 411f))
        assertEquals(CaptionBox(624, 560, 400, 40), drag.moveTo(box, 5000f, 5000f))
        assertEquals(CaptionBox(0, 0, 400, 40), drag.moveTo(box, -5000f, -5000f))
    }

    @Test
    fun theSidesChangeTheWidthOnly() {
        val drag = drag()
        assertTrue(drag.begin(box, 190f, 120f))
        assertEquals(Grab.LEFT_EDGE, drag.grab)
        assertEquals(CaptionBox(150, 100, 450, 40), drag.moveTo(box, 140f, 400f))
        assertEquals(CaptionBox(0, 100, 600, 40), drag.moveTo(box, -500f, 120f))
        assertEquals(CaptionBox(552, 100, 48, 40), drag.moveTo(box, 900f, 120f))

        assertTrue(drag.begin(box, 595f, 120f))
        assertEquals(Grab.RIGHT_EDGE, drag.grab)
        assertEquals(CaptionBox(200, 100, 500, 40), drag.moveTo(box, 695f, 0f))
        assertEquals(CaptionBox(200, 100, 824, 40), drag.moveTo(box, 5000f, 120f))
        assertEquals(CaptionBox(200, 100, 48, 40), drag.moveTo(box, 0f, 120f))
    }

    @Test
    fun besideTheCaptionTheBandGrabsAndFurtherAwayNothing() {
        val drag = drag()
        assertTrue(drag.begin(box, 400f, 160f)) // 20 below
        assertEquals(Grab.WHOLE, drag.grab)
        assertFalse(drag.begin(box, 400f, 170f))
        assertNull(drag.grab)
        assertEquals(box, drag.moveTo(box, 0f, 0f))
        assertFalse(drag.begin(box, 170f, 120f))
    }

    @Test
    fun mostOfAShortCaptionStillMovesIt() {
        val short = CaptionBox(200, 100, 60, 40)
        val drag = drag()
        assertTrue(drag.begin(short, 207f, 120f))
        assertEquals(Grab.WHOLE, drag.grab)
        assertTrue(drag.begin(short, 203f, 120f))
        assertEquals(Grab.LEFT_EDGE, drag.grab)
    }

    @Test
    fun theArrowsStopAtTheScreensEdge() {
        assertEquals(box.moved(1, 0), drag().step(box, 1, 0))
        assertNull(drag().step(CaptionBox(0, 0, 400, 40), -1, 0))
        assertNull(drag().step(CaptionBox(624, 560, 400, 40), 0, 1))
        // Stuck on one side, it still goes along it.
        assertEquals(CaptionBox(0, 1, 1024, 40), drag().step(CaptionBox(0, 0, 1024, 40), 0, 1))
    }
}
