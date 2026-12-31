package vasyl.titles.fyt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StockRdsTest {

    @Test
    fun theTunersMarkIsNoPartOfTheName() {
        assertEquals("RMF FM", StockRds.stationName("PS:RMF FM "))
        assertEquals("RMF FM", StockRds.stationName("ps: RMF FM"))
        assertEquals("RMF FM", StockRds.stationName("RMF FM"))
        assertNull(StockRds.stationName("PS:"))
    }

    @Test
    fun theTextsEndAtTheFirstZero() {
        assertEquals("RMF FM", StockRds.stationName("RMF FM\u0000\u0000x"))
        assertEquals("Song", StockRds.radioText("\u0000Song \u0000old text"))
        assertNull(StockRds.radioText("\u0000\u0000"))
    }

    @Test
    fun dashesAreNoText() {
        assertNull(StockRds.radioText("----"))
        assertNull(StockRds.stationName("PS:--------"))
        assertEquals("A-ha", StockRds.radioText("A-ha"))
    }

    @Test
    fun aProgrammeTypesNameIsNoTextButMayBeAStations() {
        assertNull(StockRds.radioText("Pop M"))
        assertEquals("Jazz", StockRds.stationName("Jazz"))
    }
}
