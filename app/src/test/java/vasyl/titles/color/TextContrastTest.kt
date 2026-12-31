package vasyl.titles.color

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextContrastTest {

    private val white = TextContrast.WHITE
    private val black = TextContrast.BLACK
    private val yellow = 0xFFFFEB3B.toInt()
    private val grey = 0xFF8C8B8B.toInt()

    private fun same(color: Int, n: Int = 3) = IntArray(n) { color }

    @Test
    fun readabilityIsTheDifferenceInLightness() {
        assertEquals(150.0, TextContrast.readability(white, black), 0.01)
        assertEquals(100.0, TextContrast.readability(black, white), 0.01)
        assertEquals(0.0, TextContrast.readability(yellow, yellow), 0.0)
        assertEquals(53.6, TextContrast.readability(black, 0xFF808080.toInt()), 0.1)
    }

    @Test
    fun onAMediumBackgroundWhiteIsReadBetter() {
        assertEquals(white, TextContrast.blackOrWhite(0xFFA0687A.toInt())) // dark pink
        assertEquals(white, TextContrast.blackOrWhite(0xFF808080.toInt()))
        assertEquals(black, TextContrast.blackOrWhite(0xFFD6C08A.toInt())) // sand
        assertEquals(black, TextContrast.blackOrWhite(0xFFA0A0A0.toInt()))
    }

    @Test
    fun whiteOrBlackReadsWellOnEveryGrey() {
        for (v in 0..255) {
            val grey = black or (v shl 16) or (v shl 8) or v
            assertTrue("$v", TextContrast.readability(TextContrast.blackOrWhite(grey), grey) >= TextContrast.GOOD)
        }
    }

    @Test
    fun theUsersColourStaysWhereItCanBeRead() {
        assertArrayEquals(same(yellow), TextContrast.choose(same(black), null, yellow))
        assertArrayEquals(same(yellow), TextContrast.choose(same(black), same(white), yellow))
    }

    @Test
    fun onItsOwnColourTheTextTurnsBlackOrWhite() {
        assertArrayEquals(same(black), TextContrast.choose(same(white), null, white))
        assertArrayEquals(same(black), TextContrast.choose(same(yellow), same(yellow), yellow))
        assertArrayEquals(same(white), TextContrast.choose(same(0xFF101040.toInt()), null, 0xFF202020.toInt()))
    }

    @Test
    fun aLineOverTwoBackgroundsGetsTwoColours() {
        val chosen = TextContrast.choose(intArrayOf(black, black, white, white), null, white)
        assertArrayEquals(intArrayOf(white, white, black, black), chosen)
    }

    @Test
    fun oneColourIsKeptWhileItReadsOnAllOfTheLine() {
        val mixed = intArrayOf(0xFF404040.toInt(), black, 0xFF303060.toInt())
        assertArrayEquals(same(white), TextContrast.choose(mixed, null, white))
        // Neither reads well on both, one of them well enough.
        val hard = intArrayOf(black, 0xFF989898.toInt())
        assertTrue(TextContrast.readability(white, hard[1]) in TextContrast.KEEP..TextContrast.GOOD)
        assertArrayEquals(same(white, 2), TextContrast.choose(hard, null, white))
    }

    @Test
    fun aBackgroundAroundTheLimitDoesNotMakeItFlicker() {
        val darker = same(0xFF888888.toInt())
        val lighter = same(0xFF989898.toInt())
        var shown = TextContrast.choose(darker, null, white)
        assertArrayEquals(same(white), shown)
        repeat(4) {
            shown = TextContrast.choose(if (it % 2 == 0) lighter else darker, shown, white)
            assertArrayEquals(same(white), shown)
        }
        // The same the other way round: black stays until the user's colour reads well.
        assertArrayEquals(same(black), TextContrast.choose(lighter, same(black), white))
    }

    @Test
    fun everyColourChosenCanBeRead() {
        for (v in 0..255 step 5) {
            val background = black or (v shl 16) or (v shl 8) or v
            for (own in intArrayOf(white, black, yellow, grey)) {
                for (shown in listOf(null, same(white), same(black), same(own))) {
                    val chosen = TextContrast.choose(same(background), shown, own)
                    chosen.forEach { assertTrue("$v", TextContrast.readability(it, background) >= TextContrast.KEEP) }
                }
            }
        }
    }

    @Test
    fun aNewNumberOfSlicesStartsAnew() {
        assertArrayEquals(same(black, 5), TextContrast.choose(same(white, 5), same(white, 3), white))
        assertEquals(0, TextContrast.choose(IntArray(0), null, white).size)
    }

    @Test
    fun aSliceWithSeveralBackgroundsTakesTheColourReadOnMostOfIt() {
        val iconBlue = 0xFF4E8DF5.toInt()
        val night = 0xFF0E0E16.toInt()
        // Both can be read on this blue, only black on the white below it.
        assertArrayEquals(
            intArrayOf(TextContrast.BLACK),
            TextContrast.choose(intArrayOf(iconBlue, iconBlue, iconBlue, TextContrast.WHITE, TextContrast.WHITE), null, TextContrast.WHITE, 5),
        )
        // Nothing can be read on both of these: the larger part decides.
        assertArrayEquals(
            intArrayOf(TextContrast.WHITE, TextContrast.BLACK),
            TextContrast.choose(
                intArrayOf(night, night, night, TextContrast.WHITE, night) +
                    intArrayOf(night, TextContrast.WHITE, TextContrast.WHITE, TextContrast.WHITE, TextContrast.WHITE),
                null, TextContrast.WHITE, 5,
            ),
        )
    }

    @Test
    fun aSmallBrightSpotDoesNotTakeTheUsersColourAway() {
        val night = 0xFF0E0E16.toInt()
        val yellow = 0xFFFFE000.toInt()
        assertArrayEquals(
            intArrayOf(yellow, yellow),
            TextContrast.choose(
                intArrayOf(night, night, night, night, TextContrast.WHITE) + IntArray(5) { night }, null, yellow, 5,
            ),
        )
    }

    @Test
    fun theSlicesFollowTheSizeOfTheLetters() {
        assertEquals(43, TextContrast.sliceCount(450, 30))
        assertEquals(1, TextContrast.sliceCount(10, 30))
        assertEquals(128, TextContrast.sliceCount(5000, 30))
        assertEquals(1, TextContrast.sliceCount(0, 0))
    }

    @Test
    fun theOutlineIsTheOppositeOfTheLetters() {
        assertEquals(black, TextContrast.outlineFor(white))
        assertEquals(white, TextContrast.outlineFor(black))
        assertEquals(black, TextContrast.outlineFor(yellow))
    }
}
