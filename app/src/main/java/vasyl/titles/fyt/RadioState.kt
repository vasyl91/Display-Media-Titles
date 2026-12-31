package vasyl.titles.fyt

/**
 * The FM / AM station tuned in, from com.syu.ms (radio module). Free of android.* and unit tested.
 *
 * Rules (the two lines of the FYT Launcher Mod's RadioLines, as title and artist):
 * - the radio plays exactly while the MCU's sound channel is the radio's (1);
 * - the title names the station: its RDS name (PS), else the name the unit keeps for the frequency
 *   ([keptName], see [StationNames]), else the frequency ("FM 101.50");
 * - the artist is the station's RDS text (RT, most often "artist - title" of what is on air), else
 *   the frequency with its unit when the station has a name, else empty: the title already is the
 *   frequency then;
 * - what counts as a name and as a text says [StockRds];
 * - a new frequency drops everything known about the station before;
 * - without a frequency there is no title, so nothing is shown.
 *
 * The widgets show these two lines; the title on the screen is made of them by [RadioCaption].
 */
data class RadioState(
    val freq: Int = 0,
    val ps: String = "",
    val text: String = "",
    val keptName: String = "",
) {

    fun withFreq(newFreq: Int): RadioState = if (newFreq == freq) this else RadioState(newFreq)

    fun withPs(newPs: String?): RadioState = copy(ps = newPs.orEmpty())

    fun withText(newText: String?): RadioState = copy(text = newText.orEmpty())

    /** The name kept for [forFreq]; an answer for a station tuned away from meanwhile is dropped. */
    fun withKeptName(forFreq: Int, name: String?): RadioState =
        if (forFreq == freq) copy(keptName = name.orEmpty()) else this

    private val stationName: String?
        get() = StockRds.stationName(ps) ?: StockText.validTag(keptName)

    val title: String?
        get() = if (freq <= 0) null else stationName ?: StockFreq.title(freq)

    /** What is on air as the station says it, "" for nothing. */
    val radioText: String
        get() = if (freq <= 0) "" else StockRds.radioText(text).orEmpty()

    val artist: String
        get() = when {
            freq <= 0 -> ""
            else -> radioText.ifEmpty { if (stationName != null) StockFreq.titleWithUnit(freq) else "" }
        }

    /** Identifies the station for the track's path; read back by [freqOf]. */
    val key: String
        get() = KEY + freq

    fun isPlaying(channel: Int): Boolean = channel == MsProtocol.CH_RADIO

    companion object {
        private const val KEY = "stock-radio:/"

        /** The frequency of a radio track's path, 0 for another path. */
        fun freqOf(path: String): Int =
            if (path.startsWith(KEY)) path.substring(KEY.length).toIntOrNull() ?: 0 else 0
    }
}
