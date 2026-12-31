package vasyl.titles.widget

/**
 * The play / pause symbol of the widgets around a press, and whether a press is taken. Free of
 * android.* and unit tested; the rules of the FYT Launcher Mod's PlayPauseRequest.
 *
 * Rules:
 * - A press is taken when no earlier one still waits for its answer. A second press in that time
 *   used to toggle the player once more.
 * - A press that is taken shows the opposite symbol at once, before the player answers, and keeps
 *   it: a player that goes on reporting its old state for a moment does not put the old symbol
 *   back.
 * - The wait ends when the player reports another state than at the press, or after [HOLD_MS]: a
 *   player that did not react (not running, or the command was lost) cannot leave a false symbol
 *   behind.
 *
 * Thread safe: presses come from the widgets' action callbacks, reports from the widgets' updater.
 * Times are of a clock that does not jump.
 */
class PlayPauseHold {

    /** Until when the press waits, 0 for none waiting. */
    private var until = 0L
    private var playingAtPress = false

    /**
     * A press while the player reports [playing].
     *
     * @return whether it is taken
     */
    @Synchronized
    fun press(playing: Boolean, nowMs: Long): Boolean {
        if (isWaiting(playing, nowMs)) return false
        playingAtPress = playing
        until = nowMs + HOLD_MS
        return true
    }

    /** Whether the widgets show "playing" when the player reports [playing]. */
    @Synchronized
    fun shows(playing: Boolean, nowMs: Long): Boolean =
        if (isWaiting(playing, nowMs)) !playingAtPress else playing

    private fun isWaiting(playing: Boolean, nowMs: Long): Boolean {
        if (until == 0L) return false
        if (nowMs >= until || playing != playingAtPress) {
            until = 0L
            return false
        }
        return true
    }

    companion object {
        const val HOLD_MS = 2_000L
    }
}
