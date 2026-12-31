package vasyl.titles.fyt

import android.content.Context
import android.content.SharedPreferences
import vasyl.titles.AppPrefs
import vasyl.titles.device.DeviceIdentity
import vasyl.titles.device.FytPlatform.Chipset

/**
 * The settings of the FM / AM radio.
 *
 * Rules:
 * - "Show the radio" is there on the FYT units only. It is on for the 7870, whose radio has been
 *   shown since it can be read, and off for the others (the 7862), which showed only what
 *   com.syu.music plays until the user asks for more. Off, the radio is shown neither in the title
 *   nor in the widgets, and on units other than the 7870 com.syu.ms is not even bound.
 * - "Station name beside the track" is on, with the station after the track, as before it was a
 *   setting; see [RadioCaption].
 */
object RadioSettings {

    const val PREF_SHOWN = "radio_shown"
    const val PREF_STATION = "radio_station_beside"
    const val PREF_PLACE = "radio_station_place"

    /** Whether this unit has a radio the app can read. */
    fun isOffered(): Boolean = DeviceIdentity.chipset() != Chipset.NOT_FYT

    fun isShown(context: Context): Boolean =
        isOffered() && AppPrefs.main(context).getBoolean(PREF_SHOWN, DeviceIdentity.is7870())

    fun isStationBeside(prefs: SharedPreferences): Boolean = prefs.getBoolean(PREF_STATION, true)

    fun place(prefs: SharedPreferences): StationPlace = StationPlace.of(prefs.getString(PREF_PLACE, null))

    /** Where the station stands beside the track; null when it is not to be there. */
    fun placeIfBeside(prefs: SharedPreferences): StationPlace? = if (isStationBeside(prefs)) place(prefs) else null
}
