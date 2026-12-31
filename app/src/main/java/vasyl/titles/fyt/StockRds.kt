package vasyl.titles.fyt

import java.util.Locale

/**
 * The texts a station sends by RDS as com.syu.ms hands them on (radio module): its name, PS (code
 * 26), and its text, RT (code 13, FYT's own name for it is U_RDS_TEXT). Free of android.* and unit
 * tested; the same rules as the FYT Launcher Mod's com.fyt.car.RdsText.
 *
 * Rules:
 * - The tuner inside com.syu.ms (the 7862) puts "PS:" in front of the name, for its own radio
 *   screen; the MCU's tuner (the 7870) sends the bare name. The mark is no part of the name.
 * - The texts come from a fixed buffer of the tuner: they end at the first zero character.
 * - A text of dashes is none: com.syu.ms sends "----" for "no text".
 * - A text that is only the name of a programme type is none. com.syu.media, the 7870's radio app,
 *   writes code 13 into the field where it also shows the programme type (code 5), so on some
 *   firmware the type's name may arrive here. The names are the ones of FYT's own table
 *   (RadioConstants.PTY_DISPLAY), which pads them with spaces.
 */
object StockRds {

    private const val PS_MARK = "PS:"

    private val PROGRAMME_TYPES = setOf(
        "no pty", "news", "affairs", "info", "sport", "educate", "drama", "culture", "science", "varied",
        "pop m", "rock m", "easy m", "light m", "classics", "other m", "weather", "finance", "children",
        "social", "religion", "phone in", "travel", "leisure", "jazz", "country", "nation m", "oldies",
        "folk m", "document", "test", "alarm", "pty seek", "ta on", "ta off", "ta seek", "af on", "af off",
        "af seek",
    )

    /** The station's name, null for none. */
    fun stationName(raw: String?): String? {
        val text = clean(raw)
        val name = if (text.startsWith(PS_MARK, ignoreCase = true)) text.substring(PS_MARK.length) else text
        return StockText.validTag(name)?.takeUnless(::isDashes)
    }

    /** The station's text, null for none. */
    fun radioText(raw: String?): String? =
        StockText.validTag(clean(raw))?.takeUnless { isDashes(it) || it.lowercase(Locale.ROOT) in PROGRAMME_TYPES }

    private fun clean(raw: String?): String = raw.orEmpty().trim { it <= ' ' }.substringBefore('\u0000').trim()

    private fun isDashes(text: String): Boolean = text.all { it == '-' }
}
