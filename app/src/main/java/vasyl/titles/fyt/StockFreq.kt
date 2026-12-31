package vasyl.titles.fyt

import java.util.Locale
import kotlin.math.abs

/**
 * Radio frequencies as com.syu.ms reports them (radio module, code 1): FM in units of 10 kHz
 * (10150 is 101.50 MHz), AM in kHz (1008). Above 5000 is FM, as FYT's radio widget reads it.
 */
object StockFreq {

    fun isFm(freq: Int): Boolean = freq > 5000

    /** "101.50" / "1008"; integers only, a float would turn 10150 into 101.5 at times. */
    fun format(freq: Int): String =
        if (isFm(freq)) String.format(Locale.US, "%d.%02d", freq / 100, freq % 100) else freq.toString()

    /** "FM 101.50" / "AM 1008": a station without a name. */
    fun title(freq: Int): String = (if (isFm(freq)) "FM " else "AM ") + format(freq)

    /** "FM 101.50 MHz" / "AM 1008 kHz". */
    fun titleWithUnit(freq: Int): String = title(freq) + if (isFm(freq)) " MHz" else " kHz"

    /**
     * Whether a frequency as a file writes it ("101.5", "101.50", "101,5", "1008") is [freq].
     * Compared as numbers, as the users' files are not all written alike.
     */
    fun isSame(written: String?, freq: Int): Boolean {
        val value = written?.trim()?.replace(',', '.')?.toDoubleOrNull() ?: return false
        return if (isFm(freq)) abs(value - freq / 100.0) < 0.005 else abs(value - freq) < 0.5
    }
}
