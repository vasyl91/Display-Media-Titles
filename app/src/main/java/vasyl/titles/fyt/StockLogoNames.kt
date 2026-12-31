package vasyl.titles.fyt

/**
 * The names of the station logos in /sdcard/radio_logo, "<station>_<frequency>.png", read as
 * com.syu.media reads them (RadioIconCache.coverSave; the same rules as the FYT Launcher Mod's
 * StockLogoNames). Free of android.* and unit tested.
 *
 * Rules: exactly two parts at "_"; the ending is ".png" exactly; the frequency without its dots is
 * a whole number in com.syu.ms's units ("90.40" is 9040, "90.4" is 904 and so not that station).
 */
object StockLogoNames {

    data class Logo(val name: String, val freq: Int)

    fun parse(fileName: String?): Logo? {
        if (fileName == null || !fileName.endsWith(SUFFIX)) return null
        val parts = fileName.split('_')
        if (parts.size != 2 || parts[0].isBlank()) return null
        val freq = parts[1].removeSuffix(SUFFIX).replace(".", "").toIntOrNull() ?: return null
        return Logo(parts[0].trim(), freq)
    }

    private const val SUFFIX = ".png"
}
