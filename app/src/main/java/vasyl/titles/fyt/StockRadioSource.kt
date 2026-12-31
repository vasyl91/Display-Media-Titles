package vasyl.titles.fyt

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import vasyl.titles.FytOrigin

/**
 * The FM / AM radio of the FYT units whose music comes from com.syu.music (the 7862 and the like),
 * read from com.syu.ms as on the 7870 ([MsToolkitClient]; there Stock7870Source reads it with
 * everything else). After the FYT Launcher Mod's StockRadioSource.
 *
 * What these units report: always the frequency. The station's name and text (RDS) only with a
 * tuner that com.syu.ms reads itself, and only with RDS supported and turned on in the radio app;
 * else the name is the one of the unit's files, if it has any ([StationNames]).
 *
 * Rules:
 * - Runs only with "Show the radio" on ([RadioSettings]); off, com.syu.ms is not bound at all.
 * - The radio is shown while the MCU's sound channel is the radio's, and removed when it is not.
 * - Name and text come in separate updates: they are published [DEBOUNCE_MS] after the first of a
 *   burst.
 * - Only the widgets' buttons are sent ([control]); nothing is started without a press.
 *
 * [start] and [stop] are called on the main thread and may be called again and again.
 */
object StockRadioSource {

    private const val TAG = "DmtStockRadio"
    private const val DEBOUNCE_MS = 300L

    /** The radio app of these units: it is what an excluded radio and the widget's cover go by. */
    const val PACKAGE = "com.syu.radio"

    @Volatile
    private var run: Run? = null

    fun start(context: Context) {
        if (run == null) run = Run(context.applicationContext).also { it.start() }
    }

    /** Stops reading the radio and removes what it showed. */
    fun stop() {
        run?.stop()
        run = null
    }

    /**
     * Sends a widget button to the radio. [onResult] says whether it went out; false when the radio
     * is not read. Any thread; [onResult] may come on another one.
     */
    fun control(action: StockAction, onResult: (Boolean) -> Unit) {
        run?.control(action, onResult) ?: onResult(false)
    }

    private class Run(app: Context) : MsToolkitClient.Listener {

        private val thread = HandlerThread("FytRadio").apply { start() }
        private val worker = Handler(thread.looper)
        private val ms = MsToolkitClient(app, worker, listOf(MsProtocol.MODULE_MAIN, MsProtocol.MODULE_RADIO), this)
        private val names = StationNames(app, worker, Stations.of(app, is7870 = false)) { freq, name ->
            radio = radio.withKeptName(freq, name)
            publishSoon()
        }
        private val publisher = StockPublisher(TAG, worker, setOf(FytOrigin.RADIO), ::evaluate)

        // worker thread only
        private var channel = Stock7870Arbiter.CHANNEL_UNKNOWN
        private var radio = RadioState()
        private var publishPending = false
        private val publish = Runnable { publishPending = false; evaluate() }

        fun start() {
            Log.i(TAG, "reading the radio from ${MsProtocol.PACKAGE}")
            ms.start()
        }

        fun stop() {
            ms.stop()
            worker.post {
                names.stop()
                worker.removeCallbacks(publish)
                publisher.stop()
            }
            thread.quitSafely()
        }

        fun control(action: StockAction, onResult: (Boolean) -> Unit) {
            val posted = worker.post {
                val commands = StockControls.radioCommands(action, channel)
                // Nothing to do (next on a radio that is off) is no failure: nothing opens.
                val sent = commands.all { ms.cmd(it.module, it.code, it.ints) }
                Log.d(TAG, "$action on channel $channel -> $commands ${if (sent) "sent" else "failed"}")
                onResult(sent)
            }
            if (!posted) onResult(false)
        }

        private fun evaluate() {
            publisher.show(
                if (radio.isPlaying(channel)) {
                    StockTracks.radio(radio, channel, SystemClock.elapsedRealtime())
                } else {
                    null
                }
            )
        }

        private fun publishSoon() {
            if (publishPending || !radio.isPlaying(channel)) return
            publishPending = true
            worker.postDelayed(publish, DEBOUNCE_MS)
        }

        override fun onUpdate(module: Int, code: Int, ints: IntArray?, strs: Array<String?>?) {
            val int = ints?.firstOrNull()
            val str = strs?.firstOrNull()
            if (module == MsProtocol.MODULE_MAIN) {
                if (code == MsProtocol.MAIN_APP_ID && int != null) onChannel(int)
                return
            }
            when (code) {
                MsProtocol.RADIO_FREQ -> if (int != null && int != radio.freq) {
                    radio = radio.withFreq(int)
                    if (radio.isPlaying(channel)) names.request(int)
                }
                MsProtocol.RADIO_PS -> radio = radio.withPs(str)
                MsProtocol.RADIO_TEXT -> radio = radio.withText(str)
            }
            publishSoon()
        }

        private fun onChannel(newChannel: Int) {
            val before = radio.isPlaying(channel)
            channel = newChannel
            val now = radio.isPlaying(channel)
            if (now && !before) {
                ms.registerAgain(MsProtocol.MODULE_RADIO) // it reports what it holds
                names.onRadioShown()
                names.request(radio.freq)
            } else if (before && !now) {
                names.onRadioHidden()
            }
            evaluate()
        }

        override fun onGone() {
            if (radio.isPlaying(channel)) names.onRadioHidden()
            channel = Stock7870Arbiter.CHANNEL_UNKNOWN
            radio = RadioState()
            evaluate()
        }
    }
}
