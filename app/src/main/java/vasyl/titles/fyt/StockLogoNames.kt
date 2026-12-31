package vasyl.titles.fyt

/**
 * The files the radio apps of the FYT units keep station names and logos in. Free of android.* and
 * unit tested.
 *
 * Rules:
 * - com.syu.media (the 7870, RadioIconCache.coverSave; [parse]) names a logo
 *   "<station>_<frequency>.png" with exactly two parts at "_", the ending exactly ".png" and the
 *   frequency, without its dots, a whole number in com.syu.ms's units ("90.40" is 9040, "90.4" is
 *   904 and so not that station).
 * - com.syu.radio (the 7862 and the others; [parseRadioApp]) splits at the last "_", so the name
 *   may have one, takes ".PNG" too and compares the frequency as a number ([StockFreq.isSame]).
 * - Some units have a list as well, fmbd/fmbd.txt ([findInList]): "id,city,logo,name,rate"
 *   entries with "|" between them; the lines run on into each other.
 * The same rules as the FYT Launcher Mod's StockLogoNames, StockFreq and StockRadioSource.
 */
object StockLogoNames {

    data class Logo(val name: String, val freq: Int)

    /** A station of a file whose frequency is written as the user likes. */
    data class Station(val name: String, val logo: String)

    fun parse(fileName: String?): Logo? {
        if (fileName == null || !fileName.endsWith(SUFFIX)) return null
        val parts = fileName.split('_')
        if (parts.size != 2 || parts[0].isBlank()) return null
        val freq = parts[1].removeSuffix(SUFFIX).replace(".", "").toIntOrNull() ?: return null
        return Logo(parts[0].trim(), freq)
    }

    /** The station's name when [fileName] is com.syu.radio's logo of [freq], null otherwise. */
    fun parseRadioApp(fileName: String?, freq: Int): String? {
        if (fileName == null || !fileName.endsWith(SUFFIX, ignoreCase = true)) return null
        val base = fileName.dropLast(SUFFIX.length)
        val cut = base.lastIndexOf('_')
        if (cut <= 0 || !StockFreq.isSame(base.substring(cut + 1), freq)) return null
        return base.substring(0, cut).trim().ifEmpty { null }
    }

    /** The station of [freq] in the text of fmbd.txt, its logo a file name of the same folder. */
    fun findInList(list: String, freq: Int): Station? = list.splitToSequence('|')
        .map { it.split(',') }
        .firstOrNull { it.size >= 5 && StockFreq.isSame(it[4], freq) && it[3].isNotBlank() }
        ?.let { Station(it[3].trim(), it[2].trim()) }

    /**
     * The picture com.syu.media shows for a station without a logo, one of its drawables radio1 to
     * radio3. The app picks one at random; here it goes by the frequency, so it stays the same.
     */
    fun fallbackDrawable(freq: Int): String = "radio" + (1 + Math.floorMod(freq, 3))

    private const val SUFFIX = ".png"
}
