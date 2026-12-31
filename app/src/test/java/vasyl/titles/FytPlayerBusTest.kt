package vasyl.titles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FytPlayerBusTest {

    private fun track(at: Long, playing: Boolean = true, title: String = "Song", origin: FytOrigin = FytOrigin.SYU_MUSIC) =
        FytTrack(playing, title, "Artist", "Album", "/storage/usb/Song.mp3", 1000L, 0L, origin, at)

    @Test
    fun theSameStateWithinTheWindowIsARepeat() {
        assertTrue(isRepeatedUpdate(track(1000), track(1500), 1000))
    }

    @Test
    fun anUpdateOnceASecondIsNoRepeat() {
        assertFalse(isRepeatedUpdate(track(1000), track(2000), 1000))
    }

    @Test
    fun theOriginDoesNotMatter() {
        // A launcher's relay of com.syu.music's update is the same update.
        assertTrue(isRepeatedUpdate(track(1000), track(1200, origin = FytOrigin.LAUNCHER_RELAY), 1000))
    }

    @Test
    fun anotherStateIsNoRepeat() {
        assertFalse(isRepeatedUpdate(track(1000), track(1100, playing = false), 1000))
        assertFalse(isRepeatedUpdate(track(1000), track(1100, title = "Other"), 1000))
        assertFalse(isRepeatedUpdate(null, track(1100), 1000))
    }

    @Test
    fun anEarlierTimeIsNoRepeat() {
        assertFalse(isRepeatedUpdate(track(2000), track(1000), 1000))
    }

    @Test
    fun anotherRadioTextOrPictureIsNoRepeat() {
        assertFalse(isRepeatedUpdate(track(1000), track(1100).copy(radioText = "Song on air"), 1000))
        assertFalse(isRepeatedUpdate(track(1000), track(1100).copy(icon = "one"), 1000))
    }

    @Test
    fun everyOriginIsReadDirectlyOrComSyuMusics() {
        for (origin in FytOrigin.entries) {
            assertEquals(origin.name, origin.isDirectStock, origin !in FytOrigin.SYU_MUSIC_PLAYER)
        }
        assertFalse(FytOrigin.SYU_MUSIC.isDirectStock)
        assertTrue(FytOrigin.RADIO.isDirectStock)
    }

    @Test
    fun whileTheRadioPlaysComSyuMusicIsNotHeard() {
        FytPlayerBus.publish(track(1000, title = "Station", origin = FytOrigin.RADIO))
        FytPlayerBus.publish(track(1100, title = "Song", playing = false))
        FytPlayerBus.publish(track(1200, title = "Song", origin = FytOrigin.LAUNCHER_RELAY))
        FytPlayerBus.publishRemove(FytOrigin.SYU_MUSIC_PLAYER)
        assertEquals("Station", FytPlayerBus.last.value!!.title)
        assertTrue(FytPlayerBus.last.value!!.playing)

        FytPlayerBus.publishRemove(setOf(FytOrigin.RADIO))
        assertFalse(FytPlayerBus.last.value!!.playing)
        FytPlayerBus.publish(track(3000, title = "Song"))
        assertEquals("Song", FytPlayerBus.last.value!!.title)
    }
}
