package vasyl.titles.overlay

import android.app.Dialog
import android.os.Bundle
import androidx.appcompat.app.AlertDialog
import androidx.core.content.edit
import androidx.fragment.app.DialogFragment
import vasyl.titles.AppPrefs
import vasyl.titles.NotificationListener
import vasyl.titles.R
import vasyl.titles.fyt.RadioSettings
import vasyl.titles.fyt.StationPlace

/**
 * Where the radio's station stands beside the track. The three places are written as the title
 * will show them, and a choice is on the screen at once.
 */
class StationPlaceDialog : DialogFragment() {

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val prefs = AppPrefs.main(requireContext())
        val track = getString(R.string.radio_station_track)
        val station = getString(R.string.radio_station_name)
        val places = StationPlace.entries
        return AlertDialog.Builder(requireContext())
            .setTitle(R.string.radio_station)
            .setSingleChoiceItems(
                places.map { it.join(track, station) }.toTypedArray(),
                places.indexOf(RadioSettings.place(prefs)),
            ) { dialog, which ->
                prefs.edit { putString(RadioSettings.PREF_PLACE, places[which].value) }
                NotificationListener.refreshNow()
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
    }

    companion object {
        const val TAG = "station_place"
    }
}
