package vasyl.titles.fyt

/**
 * The phone's song over FYT's Bluetooth, from com.syu.ms (BT module). Free of android.* and unit
 * tested.
 *
 * Rules:
 * - BT audio plays only while the phone reports it plays (code 13 == 1) and the MCU's sound
 *   channel is BT's (3); the phone may keep "playing" while another source is heard;
 * - without a title there is nothing to show: no placeholder text is made up;
 * - a title cleared for a moment is still the song before, as in the FYT Launcher Mod
 *   (StockBtCover.titleChange): com.syu.ms clears the title between two songs and when its codes
 *   are registered again. The song stays for [HOLD_MS]; without a new title by then it goes.
 */
data class BtState(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val phonePlaying: Boolean = false,
    /** The song whose title was cleared, and when. */
    private val held: Song? = null,
    private val clearedAtMs: Long = 0L,
) {
    data class Song(val title: String, val artist: String, val album: String) {
        /** Identifies the song for the track's path. */
        val key: String
            get() = "stock-bt:/" + Integer.toHexString(listOf(title, artist, album).hashCode())
    }

    fun withTitle(newTitle: String?, atMs: Long): BtState {
        val current = song()
        return when {
            StockText.validTag(newTitle) != null -> copy(title = newTitle.orEmpty(), held = null)
            current != null -> copy(title = newTitle.orEmpty(), held = current, clearedAtMs = atMs)
            else -> copy(title = newTitle.orEmpty())
        }
    }

    fun withArtist(newArtist: String?): BtState = copy(artist = newArtist.orEmpty())

    fun withAlbum(newAlbum: String?): BtState = copy(album = newAlbum.orEmpty())

    /** The song to show at [atMs], null for none. */
    fun shown(atMs: Long): Song? = song() ?: held?.takeIf { atMs - clearedAtMs < HOLD_MS }

    private fun song(): Song? = StockText.validTag(title)?.let {
        Song(it, StockText.validTag(artist).orEmpty(), StockText.validTag(album).orEmpty())
    }

    fun isPlaying(channel: Int): Boolean = phonePlaying && channel == MsProtocol.CH_BT

    companion object {
        const val HOLD_MS = 2_500L
    }
}
