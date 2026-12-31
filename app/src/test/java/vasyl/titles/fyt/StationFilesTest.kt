package vasyl.titles.fyt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The files of com.syu.radio, the radio app of the FYT 7862. */
class StationFilesTest {

    @Test
    fun aFrequencyIsComparedAsANumber() {
        for (written in listOf("101.5", "101.50", "101,5", " 101.5 ")) assertTrue(written, StockFreq.isSame(written, 10150))
        assertFalse(StockFreq.isSame("101.6", 10150))
        assertTrue(StockFreq.isSame("1008", 1008))
        assertFalse(StockFreq.isSame("1017", 1008))
        for (written in listOf(null, "", "x")) assertFalse(StockFreq.isSame(written, 10150))
    }

    @Test
    fun aLogoIsNamedByItsStationAndFrequency() {
        assertEquals("RMF FM", StockLogoNames.parseRadioApp("RMF FM_98.8.png", 9880))
        assertEquals("R_M_F", StockLogoNames.parseRadioApp("R_M_F_98.80.PNG", 9880))
        for (name in listOf(null, "RMF.png", "_98.8.png", "RMF_98.8.jpg", "RMF_99.8.png")) {
            assertNull(name, StockLogoNames.parseRadioApp(name, 9880))
        }
    }

    @Test
    fun theListRunsOnFromLineToLine() {
        val list = "1,Krakow,rmf.png,RMF FM,98.8|2,Krakow,zet,Radio Zet,104.1|\n3,Krakow,x,,90.2|bad"
        assertEquals(StockLogoNames.Station("RMF FM", "rmf.png"), StockLogoNames.findInList(list, 9880))
        assertEquals("Radio Zet", StockLogoNames.findInList(list, 10410)!!.name)
        assertNull(StockLogoNames.findInList(list, 9020)) // has no name
        assertNull(StockLogoNames.findInList(list, 8750))
        assertNull(StockLogoNames.findInList("", 9880))
    }

    @Test
    fun aStationKeepsItsStandInPicture() {
        assertEquals(StockLogoNames.fallbackDrawable(10150), StockLogoNames.fallbackDrawable(10150))
        assertEquals(setOf("radio1", "radio2", "radio3"), (1..3).map(StockLogoNames::fallbackDrawable).toSet())
    }

    @Test
    fun aRadioTracksPathSaysItsFrequency() {
        assertEquals(10150, RadioState.freqOf(RadioState(10150).key))
        assertEquals(0, RadioState.freqOf("/storage/usb/a.mp3"))
        assertEquals(0, RadioState.freqOf("stock-radio:/x"))
    }
}
