package vasyl.titles.fyt

/**
 * Where the station stands beside the track; [value] is what the settings keep. The same places
 * and values as the FYT Launcher Mod's RadioLines.StationPlace.
 */
enum class StationPlace(val value: String) {
    AFTER("after"),
    BEFORE("before"),
    IN_BRACKETS("brackets");

    /** The track and the station as one text; the settings show the places with it too. */
    fun join(track: String, station: String): String = when (this) {
        AFTER -> "$track - $station"
        BEFORE -> "$station - $track"
        IN_BRACKETS -> "$track ($station)"
    }

    companion object {
        /** The place of a stored value; the station after the track for one that is not known. */
        fun of(value: String?): StationPlace = entries.firstOrNull { it.value == value } ?: AFTER
    }
}

/**
 * The radio's title on the screen, one line. Free of android.* and unit tested.
 *
 * Rules:
 * - The track is what the station says is on air (RDS text). Without it the station is the title:
 *   its name, else its frequency.
 * - With "Station name beside the track" on, the station stands beside the track, in the order
 *   chosen ([StationPlace]); with it off only the track is shown.
 * - A text that only repeats the station's name is not joined to it.
 * - The setting for the artist has no say here: the station's text is one piece, the artist in it
 *   cannot be told from the title for certain.
 */
object RadioCaption {

    /** @param place where the station stands, null with the setting off */
    fun text(station: String, track: String, place: StationPlace?): String {
        val onAir = track.trim()
        return when {
            onAir.isEmpty() || onAir.equals(station.trim(), ignoreCase = true) -> station
            place == null -> onAir
            else -> place.join(onAir, station)
        }
    }
}
