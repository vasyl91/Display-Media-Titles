package vasyl.titles.fyt

/**
 * When the cover of the phone's song is taken. Free of android.* and unit tested; the rules of the
 * FYT Launcher Mod's StockBtCover.
 *
 * FYT's Bluetooth app (blink) writes the cover of the playing song to one file, whose path
 * com.syu.ms reports ([MsProtocol.BT_COVER]), a little after the song changed. Rules:
 * - A file older than the change ([TOLERANCE_MS] of grace) is the song before's.
 * - The first song after the start may have begun long ago: its file is taken whatever its age.
 * - A title cleared for a moment, or reported again, is the same song: its cover stays.
 * - The change is kept on the clock that does not jump and turned into the wall clock of the
 *   file's time when the file is read: the 7870 sets its clock after a start.
 * - The file is read [READ_DELAYS_MS] after the change, and whenever its path is reported.
 */
class BtCoverTimes {

    private var lastTitle: String? = null

    /** On the elapsed clock; null: not known, a file of any age is taken. */
    private var changedAt: Long? = null

    /** @return whether [title] is another song than the one before (the first one counts as one) */
    fun onTitle(title: String?, elapsedMs: Long): Boolean {
        val now = StockText.validTag(title) ?: return false
        val before = lastTitle
        if (now == before) return false
        lastTitle = now
        changedAt = if (before == null) null else elapsedMs
        return true
    }

    /** Whether a file last modified at [modifiedMs] is this song's cover; both clocks as they are now. */
    fun isFresh(modifiedMs: Long, wallMs: Long, elapsedMs: Long): Boolean {
        if (modifiedMs <= 0) return false
        val changed = changedAt ?: return true
        return modifiedMs >= wallMs - (elapsedMs - changed) - TOLERANCE_MS
    }

    companion object {
        const val TOLERANCE_MS = 2_000L
        val READ_DELAYS_MS = longArrayOf(1_500L, 3_000L, 6_000L)
    }
}
