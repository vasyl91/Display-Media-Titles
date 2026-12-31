package vasyl.titles.fyt

import java.util.Locale

/**
 * The RDS text of com.syu.ms's radio module (code 13, FYT's own name for it is U_RDS_TEXT). Free of
 * android.* and unit tested.
 *
 * Rule: a text that is only the name of a programme type is none. com.syu.media, the 7870's radio
 * app, writes code 13 into the field where it also shows the programme type (code 5), so on some
 * firmware the type's name may arrive here. The names are the ones of FYT's own table
 * (RadioConstants.PTY_DISPLAY), which pads them with spaces.
 */
object StockRds {

    private val PROGRAMME_TYPES = setOf(
        "no pty", "news", "affairs", "info", "sport", "educate", "drama", "culture", "science", "varied",
        "pop m", "rock m", "easy m", "light m", "classics", "other m", "weather", "finance", "children",
        "social", "religion", "phone in", "travel", "leisure", "jazz", "country", "nation m", "oldies",
        "folk m", "document", "test", "alarm", "pty seek", "ta on", "ta off", "ta seek", "af on", "af off",
        "af seek",
    )

    /** The station's text, null for none. */
    fun radioText(value: String?): String? =
        StockText.validTag(value)?.takeUnless { it.lowercase(Locale.ROOT) in PROGRAMME_TYPES }
}
