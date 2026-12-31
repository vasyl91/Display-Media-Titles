package vasyl.titles.fyt

import org.junit.Assert.assertEquals
import org.junit.Test

class RadioCaptionTest {

    @Test
    fun theStationStandsWhereTheUserPutsIt() {
        val track = "Lady Pank - Mniej niz zero"
        assertEquals("$track - RMF FM", RadioCaption.text("RMF FM", track, StationPlace.AFTER))
        assertEquals("RMF FM - $track", RadioCaption.text("RMF FM", track, StationPlace.BEFORE))
        assertEquals("$track (RMF FM)", RadioCaption.text("RMF FM", track, StationPlace.IN_BRACKETS))
    }

    @Test
    fun switchedOffOnlyTheTrackIsShown() {
        assertEquals("Song", RadioCaption.text("RMF FM", "Song", null))
    }

    @Test
    fun withoutATrackTheStationIsTheTitle() {
        for (place in StationPlace.entries + null) {
            assertEquals("RMF FM", RadioCaption.text("RMF FM", "", place))
            assertEquals("FM 101.50", RadioCaption.text("FM 101.50", " ", place))
        }
    }

    @Test
    fun aTextThatRepeatsTheNameIsNotJoinedToIt() {
        for (place in StationPlace.entries + null) assertEquals("RMF FM", RadioCaption.text("RMF FM", "rmf fm ", place))
    }

    @Test
    fun aStationWithoutANameIsItsFrequencyBesideTheTrack() {
        val radio = RadioState(10150).withText("Song")
        assertEquals("Song (FM 101.50)", RadioCaption.text(radio.title!!, radio.radioText, StationPlace.IN_BRACKETS))
    }

    @Test
    fun theStoredValuesAreTheLaunchers() {
        assertEquals(listOf("after", "before", "brackets"), StationPlace.entries.map { it.value })
        for (place in StationPlace.entries) assertEquals(place, StationPlace.of(place.value))
        assertEquals(StationPlace.AFTER, StationPlace.of(null))
        assertEquals(StationPlace.AFTER, StationPlace.of("other"))
    }
}
