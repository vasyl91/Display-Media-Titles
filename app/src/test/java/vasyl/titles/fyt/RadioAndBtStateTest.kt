package vasyl.titles.fyt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioAndBtStateTest {

    @Test
    fun frequenciesAreWrittenAsTheRadioShowsThem() {
        assertEquals("FM 101.50", StockFreq.title(10150))
        assertEquals("FM 87.50", StockFreq.title(8750))
        assertEquals("AM 1008", StockFreq.title(1008))
        assertEquals("FM 101.50 MHz", StockFreq.titleWithUnit(10150))
        assertEquals("AM 1008 kHz", StockFreq.titleWithUnit(1008))
    }

    @Test
    fun aStationWithoutANameIsItsFrequency() {
        val radio = RadioState().withFreq(10150)
        assertEquals("FM 101.50", radio.title)
        assertEquals("", radio.artist)
    }

    @Test
    fun aNamedStationShowsItsNameAndFrequency() {
        val radio = RadioState().withFreq(10150).withPs(" RMF FM ")
        assertEquals("RMF FM", radio.title)
        assertEquals("FM 101.50 MHz", radio.artist)
    }

    @Test
    fun theRdsTextIsTheSecondLine() {
        val named = RadioState().withFreq(10150).withPs("RMF FM").withText(" Lady Pank - Mniej niz zero ")
        assertEquals("RMF FM", named.title)
        assertEquals("Lady Pank - Mniej niz zero", named.artist)
        val nameless = RadioState().withFreq(10150).withText("Lady Pank - Mniej niz zero")
        assertEquals("FM 101.50", nameless.title)
        assertEquals("Lady Pank - Mniej niz zero", nameless.artist)
        assertEquals("FM 101.50 MHz", named.withText("").artist)
    }

    @Test
    fun aProgrammeTypeIsNoRdsText() {
        assertNull(StockRds.radioText(" NO PTY "))
        assertNull(StockRds.radioText(" Rock M "))
        assertNull(StockRds.radioText(""))
        assertNull(StockRds.radioText(null))
        assertEquals("News at five", StockRds.radioText("News at five"))
        assertEquals("FM 101.50 MHz", RadioState(10150, "RMF FM", "  News  ").artist)
    }

    @Test
    fun theKeptNameStandsInForRds() {
        val radio = RadioState().withFreq(10150).withKeptName(10150, "RMF FM")
        assertEquals("RMF FM", radio.title)
        assertEquals("FM 101.50 MHz", radio.artist)
        assertEquals("RMF", radio.withPs("RMF").title)
        assertEquals("FM 101.50", radio.withKeptName(10150, null).title)
    }

    @Test
    fun aKeptNameForAStationTunedAwayFromIsDropped() {
        val radio = RadioState().withFreq(9800)
        assertEquals(radio, radio.withKeptName(10150, "RMF FM"))
    }

    @Test
    fun anotherFrequencyDropsEverythingOfTheOldStation() {
        val radio = RadioState().withFreq(10150).withPs("RMF FM").withText("a").withKeptName(10150, "b").withFreq(9800)
        assertEquals("FM 98.00", radio.title)
        assertEquals("", radio.artist)
        assertEquals(radio, radio.withFreq(9800))
    }

    @Test
    fun theLogoFilesAreReadAsTheRadioAppReadsThem() {
        assertEquals(StockLogoNames.Logo("RMF FM", 10150), StockLogoNames.parse("RMF FM_101.50.png"))
        assertEquals(StockLogoNames.Logo("Polskie Radio", 1008), StockLogoNames.parse("Polskie Radio_1008.png"))
        assertEquals(904, StockLogoNames.parse("Zet_90.4.png")!!.freq)
        listOf(null, "", "RMF.png", "R_M_F_101.50.png", "RMF_101.50.PNG", "RMF_101.50.jpg", "_101.50.png", "RMF_x.png")
            .forEach { assertNull(it, StockLogoNames.parse(it)) }
    }

    @Test
    fun withoutAFrequencyThereIsNothingToShow() {
        assertNull(RadioState().withPs("RMF FM").title)
    }

    @Test
    fun theRadioPlaysOnlyOnItsChannel() {
        val radio = RadioState(10150)
        assertTrue(radio.isPlaying(MsProtocol.CH_RADIO))
        assertFalse(radio.isPlaying(MsProtocol.CH_THIRD_PARTY))
        assertFalse(radio.isPlaying(MsProtocol.CH_MUSIC))
    }

    @Test
    fun btPlaysOnlyWhenThePhonePlaysOnTheBtChannel() {
        val bt = BtState("Song", "Artist", phonePlaying = true)
        assertTrue(bt.isPlaying(MsProtocol.CH_BT))
        assertFalse(bt.isPlaying(MsProtocol.CH_RADIO))
        assertFalse(bt.copy(phonePlaying = false).isPlaying(MsProtocol.CH_BT))
    }

    @Test
    fun btWithoutATitleHasNothingToShow() {
        assertNull(BtState("", "Artist").shown(0))
        assertNull(BtState("unknown").shown(0))
        assertEquals("", BtState("Song", "Unknown").shown(0)!!.artist)
    }

    @Test
    fun aTitleClearedForAMomentIsStillTheSongBefore() {
        val cleared = BtState("Song", "Artist").withTitle("", 1_000).withArtist("")
        assertEquals("Song", cleared.shown(1_100)!!.title)
        assertEquals("Artist", cleared.shown(1_100)!!.artist)
        assertEquals("Song", cleared.withTitle("", 2_000).shown(3_000)!!.title)
        assertNull(cleared.withTitle("", 2_000).shown(1_000 + BtState.HOLD_MS)) // cleared at 1000, not 2000
    }

    @Test
    fun theNextSongTakesOverAtOnce() {
        val next = BtState("Song", "Artist").withTitle("", 1_000).withArtist("Other").withTitle("Next", 1_200)
        assertEquals(BtState.Song("Next", "Other", ""), next.shown(1_200))
        assertNull(next.withTitle("", 5_000).shown(5_000 + BtState.HOLD_MS))
    }

    @Test
    fun anotherSongHasAnotherKey() {
        assertEquals(BtState("A", "B").shown(0)!!.key, BtState("A", "B", phonePlaying = true).shown(0)!!.key)
        assertFalse(BtState("A", "B").shown(0)!!.key == BtState("A", "C").shown(0)!!.key)
    }
}
