package vasyl.titles.color

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.EOFException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class BackgroundSlicesTest {

    private val white = TextContrast.WHITE
    private val black = TextContrast.BLACK
    private val blue = 0xFF0000FF.toInt()

    private fun pixels(w: Int, h: Int, at: (Int, Int) -> Int) = ScreenPixels(w, h, IntArray(w * h) { at(it % w, it / w) })
    private fun ink(w: Int, h: Int, at: (Int, Int) -> Boolean) = BooleanArray(w * h) { at(it % w, it / w) }

    @Test
    fun theLettersAreNotTheBackground() {
        // Six of ten columns are letters, in every colour they may have.
        for (letters in intArrayOf(white, black, blue)) {
            val isInk = { x: Int, _: Int -> x % 10 < 6 }
            val screen = pixels(40, 10) { x, y -> if (isInk(x, y)) letters else blue }
            assertArrayEquals(IntArray(4) { blue }, BackgroundSlices.find(screen, ink(40, 10, isInk), 4))
        }
    }

    @Test
    fun everySliceHasItsOwnBackground() {
        val screen = pixels(40, 10) { x, _ -> if (x < 20) black else white }
        assertArrayEquals(
            intArrayOf(black, black, white, white), BackgroundSlices.find(screen, BooleanArray(400), 4)
        )
    }

    @Test
    fun aSmallIconDoesNotCount() {
        val screen = pixels(20, 10) { x, y -> if (x in 3..7 && y in 3..7) white else black }
        assertArrayEquals(intArrayOf(black), BackgroundSlices.find(screen, BooleanArray(200), 1))
    }

    @Test
    fun severalBackgroundsOfASliceComeByTheirShare() {
        // The lower two fifths are white, as at the edge of an icon.
        val screen = pixels(20, 10) { _, y -> if (y < 6) blue else white }
        assertArrayEquals(
            intArrayOf(blue, blue, blue, white, white, blue, blue, blue, white, white),
            BackgroundSlices.find(screen, BooleanArray(200), 2, 5),
        )
    }

    @Test
    fun aSliceFullOfLettersStillHasAnAnswer() {
        val screen = pixels(10, 10) { _, _ -> blue }
        assertArrayEquals(intArrayOf(blue), BackgroundSlices.find(screen, BooleanArray(100) { true }, 1))
    }

    @Test
    fun moreSlicesThanPixelsAreAllFilled() {
        val found = BackgroundSlices.find(pixels(2, 1) { x, _ -> if (x == 0) black else white }, BooleanArray(2), 5)
        assertArrayEquals(intArrayOf(black, white, white, white, white), found)
        assertEquals(15, BackgroundSlices.find(pixels(2, 1) { _, _ -> blue }, BooleanArray(2), 3, 5).count { it == blue })
    }

    @Test
    fun largeRegionsAreThinned() {
        for ((w, h) in listOf(1 to 1, 400 to 40, 1920 to 120, 16_000 to 400)) {
            val thinned = ScreenPixels.thinned(w, h) { x, y ->
                assertTrue(x in 0 until w && y in 0 until h)
                x
            }
            assertTrue("$w x $h", thinned.argb.size <= ScreenPixels.MAX_PIXELS * 1.2)
            assertEquals(ScreenPixels.step(w, h), if (thinned.width > 1) thinned.argb[1] else 1)
        }
        assertEquals(1, ScreenPixels.divisor(1280, 720))
        assertEquals(2, ScreenPixels.divisor(2000, 1200))
    }

    @Test
    fun aRegionHasToLieOnItsScreen() {
        val region = ScreenRegion(100, 0, 400, 40, 1024, 600, 0)
        assertEquals(region, ScreenRegion.ofInts(region.toInts()))
        assertNull(ScreenRegion.ofInts(null))
        assertNull(ScreenRegion.ofInts(intArrayOf(1, 2, 3)))
        assertNull(ScreenRegion.ofInts(region.copy(left = 700).toInts()))
        assertNull(ScreenRegion.ofInts(region.copy(top = -1).toInts()))
        assertNull(ScreenRegion.ofInts(region.copy(rotation = 4).toInts()))
        assertNull(ScreenRegion.ofInts(region.copy(width = Int.MAX_VALUE).toInts()))
    }

    @Test
    fun screencapsPixelsAreCutOut() {
        val region = ScreenRegion(2, 1, 3, 2, 6, 4, 0)
        fun dump(colorSpace: Boolean, format: Int): ByteArray {
            val out = ByteBuffer.allocate(16 + 6 * 4 * 4).order(ByteOrder.LITTLE_ENDIAN)
            out.putInt(6).putInt(4).putInt(format)
            if (colorSpace) out.putInt(1)
            for (y in 0 until 4) for (x in 0 until 6) out.put(x.toByte()).put(y.toByte()).put(9).put(-1)
            return out.array().copyOf(out.position())
        }
        val expected = intArrayOf(0xFF020109.toInt(), 0xFF030109.toInt(), 0xFF040109.toInt(), 0xFF020209.toInt(), 0xFF030209.toInt(), 0xFF040209.toInt())
        assertArrayEquals(expected, ScreencapFormat.read(ByteArrayInputStream(dump(true, 1)), region, 29)!!.argb)
        assertArrayEquals(expected, ScreencapFormat.read(ByteArrayInputStream(dump(false, 1)), region, 27)!!.argb)
        assertEquals(0xFF090102.toInt(), ScreencapFormat.read(ByteArrayInputStream(dump(true, 5)), region, 29)!!.argb[0])
        assertNull(ScreencapFormat.read(ByteArrayInputStream(dump(true, 4)), region, 29))
        assertNull(ScreencapFormat.read(ByteArrayInputStream(dump(true, 1)), region.copy(screenWidth = 7), 29))
        assertNotNull(runCatching { ScreencapFormat.read(ByteArrayInputStream(dump(true, 1).copyOf(40)), region, 29) }
            .exceptionOrNull() as EOFException)
    }
}
