package vasyl.titles.fyt

/**
 * What com.syu.media's list of FM stations (content://com.syu.radio/city_station) says of the
 * station tuned in. Free of android.* and unit tested; the rules of the FYT Launcher Mod's
 * RadioStationState.
 *
 * The list holds the stations the user keeps or edited, per city ("DEF" for no city). Which city
 * is chosen is in the app's private preferences, and the same frequency is another station in
 * another city, so:
 * - a name counts from a row without a city, else from a favourite's;
 * - a cover counts from any row, a favourite's first.
 */
object StationRows {

    data class Row(val favorite: Boolean, val cover: String?, val title: String?, val city: String?)

    private const val NO_CITY = "DEF"

    /** The name the user gave the station, null for none. */
    fun titleOf(rows: List<Row>): String? {
        val named = rows.filter { !it.title.isNullOrBlank() }
        return (named.firstOrNull { it.city == NO_CITY } ?: named.firstOrNull { it.favorite })?.title?.trim()
    }

    /** The path of the station's cover, null for none. */
    fun coverOf(rows: List<Row>): String? {
        val covered = rows.filter { !it.cover.isNullOrBlank() }
        return (covered.firstOrNull { it.favorite } ?: covered.firstOrNull())?.cover?.trim()
    }
}
